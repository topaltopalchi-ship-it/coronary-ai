#!/usr/bin/env python3
"""Train one research-only binary complication-region segmentation model.

This is not a complete complication detector. Each run handles exactly one
complication/region pair. Independent reviewer masks remain separate training
targets; patients are split before training and bootstrap evaluation resamples
patients, not frames or reviewer masks.
"""
import argparse
import hashlib
import json
import math
import random
from collections import defaultdict
from pathlib import Path, PurePosixPath

import numpy as np
from PIL import Image

SCHEMA = "coronary-ai.complication-segmentation-sample"
COMPLICATION_REGIONS = {
    "dissection": {"intimal_flap", "false_lumen", "dissection_extent"},
    "perforation": {"extravascular_contrast"},
    "myocardial_bridge": {"bridged_segment", "systolic_compression", "diastolic_release"},
}
SPLITS = {"train", "val", "test"}
REQUIRED_FIELDS = {
    "schema", "version", "case_id", "patient_group_id", "split",
    "complication_type", "region", "source_mode", "source_id", "source_sha256", "source_path",
    "frame_index", "source_frame_path", "source_frame_sha256", "reviewer_id",
    "reviewer_discipline", "label", "mask_path", "mask_sha256", "width", "height",
    "researchOnly", "clinicalValidityEstablished",
}


def _sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def _safe_file(root, relative, description):
    if not isinstance(relative, str) or not relative.strip() or "\\" in relative:
        raise ValueError(f"{description} must be a non-empty POSIX relative path")
    path = PurePosixPath(relative)
    if path.is_absolute() or any(part in {"", ".", ".."} for part in path.parts):
        raise ValueError(f"{description} must not be absolute or traverse directories")
    root = Path(root).resolve()
    resolved = (root / Path(*path.parts)).resolve()
    if not resolved.is_relative_to(root) or not resolved.is_file():
        raise ValueError(f"{description} is missing or resolves outside its root")
    return resolved


def load_and_validate_index(index_path, dataset_root, mask_root,
                            complication_type, region):
    if complication_type not in COMPLICATION_REGIONS:
        raise ValueError("unsupported complication_type")
    if region not in COMPLICATION_REGIONS[complication_type]:
        raise ValueError("region is not valid for the selected complication_type")
    index_path = Path(index_path).resolve()
    dataset_root, mask_root = Path(dataset_root).resolve(), Path(mask_root).resolve()
    if not index_path.is_file() or not dataset_root.is_dir() or not mask_root.is_dir():
        raise ValueError("index file, dataset root, and mask root must exist")

    records, identities = [], set()
    patient_splits, case_splits = {}, {}
    patient_labels = defaultdict(set)
    with index_path.open("r", encoding="utf-8") as handle:
        for line_no, raw in enumerate(handle, 1):
            if not raw.strip():
                continue
            try:
                item = json.loads(raw)
            except json.JSONDecodeError as exc:
                raise ValueError(f"index line {line_no} is invalid JSON") from exc
            if not isinstance(item, dict) or set(item) != REQUIRED_FIELDS:
                raise ValueError(f"index line {line_no} has missing or unknown fields")
            if item["schema"] != SCHEMA or type(item["version"]) is not int or item["version"] != 1:
                raise ValueError(f"index line {line_no} has unsupported schema/version")
            if item["researchOnly"] is not True or item["clinicalValidityEstablished"] is not False:
                raise ValueError(f"index line {line_no} has unsafe research/clinical flags")
            if item["complication_type"] != complication_type or item["region"] != region:
                raise ValueError(f"index line {line_no} targets a different task")
            if item["split"] not in SPLITS or item["label"] not in {"present", "absent"}:
                raise ValueError(f"index line {line_no} has invalid split/label")
            if item["source_mode"] not in {"still_image", "cine_sequence"}:
                raise ValueError(f"index line {line_no} has invalid source_mode")
            for field in ("case_id", "patient_group_id", "source_id", "reviewer_id",
                          "reviewer_discipline"):
                if not isinstance(item[field], str) or not item[field].strip():
                    raise ValueError(f"index line {line_no} has empty {field}")
            if type(item["frame_index"]) is not int or item["frame_index"] < 0:
                raise ValueError(f"index line {line_no} has invalid frame_index")
            for field in ("width", "height"):
                if type(item[field]) is not int or item[field] < 1:
                    raise ValueError(f"index line {line_no} has invalid {field}")
            for field in ("source_sha256", "source_frame_sha256", "mask_sha256"):
                value = item[field]
                if not isinstance(value, str) or len(value) != 64 or any(c not in "0123456789abcdef" for c in value):
                    raise ValueError(f"index line {line_no} has invalid {field}")

            identity = (item["case_id"], item["frame_index"], item["reviewer_id"], item["region"])
            if identity in identities:
                raise ValueError(f"index line {line_no} duplicates a case/frame/reviewer/region")
            identities.add(identity)

            prior_patient_split = patient_splits.setdefault(item["patient_group_id"], item["split"])
            if prior_patient_split != item["split"]:
                raise ValueError("patient-level split leakage detected")
            prior_case_split = case_splits.setdefault(item["case_id"], item["split"])
            if prior_case_split != item["split"]:
                raise ValueError("case-level split inconsistency detected")
            patient_labels[(item["split"], item["patient_group_id"])].add(item["label"])

            source_path = _safe_file(dataset_root, item["source_path"], "source")
            if _sha256(source_path) != item["source_sha256"]:
                raise ValueError(f"index line {line_no} source checksum mismatch")
            frame_path = _safe_file(dataset_root, item["source_frame_path"], "source frame")
            mask_path = _safe_file(mask_root, item["mask_path"], "mask")
            if _sha256(frame_path) != item["source_frame_sha256"]:
                raise ValueError(f"index line {line_no} source-frame checksum mismatch")
            if _sha256(mask_path) != item["mask_sha256"]:
                raise ValueError(f"index line {line_no} mask checksum mismatch")
            try:
                with Image.open(frame_path) as image:
                    if image.format not in {"PNG", "JPEG"}:
                        raise ValueError("source frame must be PNG or JPEG")
                    image.load()
                    image_size = image.size
                with Image.open(mask_path) as mask:
                    if mask.format != "PNG" or mask.mode != "L":
                        raise ValueError("mask must be an 8-bit grayscale PNG")
                    mask.load()
                    if mask.size != (item["width"], item["height"]):
                        raise ValueError("mask dimensions differ from indexed dimensions")
                    if image_size != mask.size:
                        raise ValueError("source-frame and mask dimensions differ")
                    values = set(mask.getdata())
            except Exception as exc:
                if isinstance(exc, ValueError):
                    raise
                raise ValueError(f"index line {line_no} has unreadable image data") from exc
            if not values.issubset({0, 255}):
                raise ValueError(f"index line {line_no} mask is not binary")
            if item["label"] == "absent" and values != {0}:
                raise ValueError(f"index line {line_no} absent mask is not all-zero")
            if item["label"] == "present" and values != {0, 255}:
                raise ValueError(f"index line {line_no} present mask lacks foreground/background")

            item["_image_path"] = str(frame_path)
            item["_mask_path"] = str(mask_path)
            records.append(item)

    if not records:
        raise ValueError("segmentation index is empty")
    for split in sorted(SPLITS):
        split_records = [row for row in records if row["split"] == split]
        if not split_records:
            raise ValueError(f"{split} split is empty")
        labels = {row["label"] for row in split_records}
        if labels != {"present", "absent"}:
            raise ValueError(f"{split} split must contain present and absent target masks")
        patient_count = len({row["patient_group_id"] for row in split_records})
        if patient_count < 2:
            raise ValueError(f"{split} split requires at least two distinct patient groups")
    return records


def choose_threshold(labels, probabilities):
    best = None
    for step in range(2, 20):
        threshold = step * 0.05
        predicted = probabilities >= threshold
        truth = labels.astype(bool)
        intersection = int(np.logical_and(predicted, truth).sum())
        denominator = int(predicted.sum() + truth.sum())
        dice = (2.0 * intersection + 1e-8) / (denominator + 1e-8)
        candidate = (float(dice), float(threshold))
        if best is None or candidate[0] > best[0]:
            best = candidate
    return best[1], best[0]


def binary_metrics(labels, probabilities, threshold):
    truth = labels.astype(bool)
    predicted = probabilities >= threshold
    tp = int(np.logical_and(predicted, truth).sum())
    tn = int(np.logical_and(~predicted, ~truth).sum())
    fp = int(np.logical_and(predicted, ~truth).sum())
    fn = int(np.logical_and(~predicted, truth).sum())
    dice = (2 * tp + 1e-8) / (2 * tp + fp + fn + 1e-8)
    sensitivity = tp / (tp + fn) if tp + fn else None
    specificity = tn / (tn + fp) if tn + fp else None
    precision = tp / (tp + fp) if tp + fp else None
    return {
        "pixelConfusionMatrix": {"tp": tp, "fp": fp, "tn": tn, "fn": fn},
        "pixelDice": float(dice),
        "pixelSensitivity": sensitivity,
        "pixelSpecificity": specificity,
        "pixelPrecision": precision,
        "pixelCount": int(labels.size),
    }


def patient_cluster_bootstrap(labels_by_patient, probabilities_by_patient,
                              threshold, seed=20261215, replicates=1000):
    patients = sorted(labels_by_patient)
    if len(patients) < 2:
        return {"status": "INSUFFICIENT_PATIENTS", "patientCount": len(patients), "intervals": {}}
    rng = random.Random(seed)
    values = []
    for _ in range(replicates):
        chosen = [rng.choice(patients) for _ in patients]
        labels = np.concatenate([labels_by_patient[p] for p in chosen])
        probs = np.concatenate([probabilities_by_patient[p] for p in chosen])
        values.append(binary_metrics(labels, probs, threshold)["pixelDice"])
    values.sort()
    def percentile(fraction):
        position = (len(values) - 1) * fraction
        low, high = math.floor(position), math.ceil(position)
        if low == high:
            return float(values[low])
        weight = position - low
        return float(values[low] * (1.0 - weight) + values[high] * weight)
    return {
        "status": "RESEARCH_ONLY",
        "method": "patient_cluster_percentile",
        "seed": seed,
        "replicates": replicates,
        "patientCount": len(patients),
        "pixelDice95CI": {"lower": percentile(0.025), "upper": percentile(0.975)},
    }


def _load_tensorflow():
    try:
        import tensorflow as tf
    except ImportError as exc:
        raise RuntimeError(
            "TensorFlow is required for training. Install the supported version from training/requirements.txt."
        ) from exc
    return tf


def _build_model(tf, image_size):
    def conv_block(value, filters):
        for _ in range(2):
            value = tf.keras.layers.Conv2D(filters, 3, padding="same", use_bias=False)(value)
            value = tf.keras.layers.BatchNormalization()(value)
            value = tf.keras.layers.Activation("relu")(value)
        return value

    inputs = tf.keras.Input(shape=(image_size, image_size, 3), name="rgb_0_1")
    skips, value = [], inputs
    for filters in (16, 32, 64, 128):
        value = conv_block(value, filters)
        skips.append(value)
        value = tf.keras.layers.MaxPooling2D()(value)
    value = conv_block(value, 256)
    for filters, skip in zip((128, 64, 32, 16), reversed(skips)):
        value = tf.keras.layers.UpSampling2D(interpolation="nearest")(value)
        value = tf.keras.layers.Concatenate()([value, skip])
        value = conv_block(value, filters)
    outputs = tf.keras.layers.Conv2D(1, 1, activation="sigmoid", name="region_probability")(value)
    return tf.keras.Model(inputs, outputs, name="complication_region_unet_research")


def _make_dataset(tf, records, image_size, batch_size, training, seed):
    image_paths = [row["_image_path"] for row in records]
    mask_paths = [row["_mask_path"] for row in records]
    dataset = tf.data.Dataset.from_tensor_slices((image_paths, mask_paths))
    if training:
        dataset = dataset.shuffle(len(records), seed=seed, reshuffle_each_iteration=True)

    def decode(image_path, mask_path):
        image = tf.io.decode_image(tf.io.read_file(image_path), channels=3, expand_animations=False)
        image.set_shape([None, None, 3])
        image = tf.image.resize_with_pad(
            tf.cast(image, tf.float32) / 255.0, image_size, image_size,
            method=tf.image.ResizeMethod.BILINEAR, antialias=True
        )
        mask = tf.io.decode_png(tf.io.read_file(mask_path), channels=1, dtype=tf.uint8)
        mask = tf.image.resize_with_pad(
            tf.cast(mask, tf.float32) / 255.0, image_size, image_size,
            method=tf.image.ResizeMethod.NEAREST_NEIGHBOR
        )
        mask = tf.cast(mask >= 0.5, tf.float32)
        return image, mask

    return dataset.map(decode, num_parallel_calls=tf.data.AUTOTUNE).batch(batch_size).prefetch(tf.data.AUTOTUNE)


def _dice_loss(tf, y_true, y_pred):
    axes = (1, 2, 3)
    intersection = tf.reduce_sum(y_true * y_pred, axis=axes)
    denominator = tf.reduce_sum(y_true + y_pred, axis=axes)
    dice = (2.0 * intersection + 1e-6) / (denominator + 1e-6)
    return 1.0 - tf.reduce_mean(dice)


def _predict_pixels(model, dataset):
    labels, probabilities = [], []
    for images, masks in dataset:
        probs = model(images, training=False)
        labels.append(np.asarray(masks).reshape(-1).astype(np.uint8))
        probabilities.append(np.asarray(probs).reshape(-1).astype(np.float32))
    return np.concatenate(labels), np.concatenate(probabilities)


def _predict_by_patient(model, records, image_size, batch_size, tf):
    result_labels, result_probs = defaultdict(list), defaultdict(list)
    for row in records:
        dataset = _make_dataset(tf, [row], image_size, 1, False, 0)
        labels, probs = _predict_pixels(model, dataset)
        patient = row["patient_group_id"]
        result_labels[patient].append(labels)
        result_probs[patient].append(probs)
    return (
        {key: np.concatenate(value) for key, value in result_labels.items()},
        {key: np.concatenate(value) for key, value in result_probs.items()},
    )


def train(args):
    tf = _load_tensorflow()
    if args.epochs < 1 or args.batch_size < 1 or args.image_size < 64 or args.image_size % 16:
        raise ValueError("epochs/batch-size must be positive; image-size must be >=64 and divisible by 16")
    random.seed(args.seed)
    np.random.seed(args.seed)
    tf.random.set_seed(args.seed)

    records = load_and_validate_index(
        args.index, args.dataset_root, args.mask_root, args.complication_type, args.region
    )
    by_split = {split: [row for row in records if row["split"] == split] for split in SPLITS}
    print("Validated sample counts:", {s: len(rows) for s, rows in by_split.items()})
    print("Patient counts:", {s: len({r["patient_group_id"] for r in rows}) for s, rows in by_split.items()})
    print("Split unit: patient_group_id; reviewer masks remain separate.")

    train_ds = _make_dataset(tf, by_split["train"], args.image_size, args.batch_size, True, args.seed)
    val_ds = _make_dataset(tf, by_split["val"], args.image_size, args.batch_size, False, args.seed)
    test_ds = _make_dataset(tf, by_split["test"], args.image_size, args.batch_size, False, args.seed)

    model = _build_model(tf, args.image_size)
    def combined_loss(y_true, y_pred):
        bce = tf.reduce_mean(tf.keras.losses.binary_crossentropy(y_true, y_pred))
        return bce + _dice_loss(tf, y_true, y_pred)

    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=args.learning_rate),
        loss=combined_loss,
    )
    args.output_dir.mkdir(parents=True, exist_ok=True)
    checkpoint = args.output_dir / "best_region_segmenter.keras"
    callbacks = [
        tf.keras.callbacks.ModelCheckpoint(checkpoint, monitor="val_loss", save_best_only=True),
        tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=args.patience, restore_best_weights=True),
        tf.keras.callbacks.ReduceLROnPlateau(monitor="val_loss", factor=0.5, patience=3, min_lr=1e-6),
    ]
    history = model.fit(train_ds, validation_data=val_ds, epochs=args.epochs,
                        callbacks=callbacks, verbose=1)
    if checkpoint.exists():
        model = tf.keras.models.load_model(checkpoint, compile=False)

    val_labels, val_probs = _predict_pixels(model, val_ds)
    threshold, val_dice = choose_threshold(val_labels, val_probs)
    test_labels, test_probs = _predict_pixels(model, test_ds)
    test_metrics = binary_metrics(test_labels, test_probs, threshold)

    test_patient_labels, test_patient_probs = _predict_by_patient(
        model, by_split["test"], args.image_size, args.batch_size, tf
    )
    bootstrap = patient_cluster_bootstrap(
        test_patient_labels, test_patient_probs, threshold,
        seed=args.seed, replicates=args.bootstrap_replicates
    )

    keras_path = args.output_dir / "complication_region_segmenter.keras"
    model.save(keras_path)
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS]
    tflite_bytes = converter.convert()
    tflite_path = args.output_dir / "complication_region_segmenter.tflite"
    tflite_path.write_bytes(tflite_bytes)

    manifest = {
        "schema": "coronary-ai.complication-region-model",
        "version": 1,
        "modelVersion": args.model_version,
        "task": "binary_region_segmentation",
        "complicationType": args.complication_type,
        "region": args.region,
        "artifact": tflite_path.name,
        "artifactSha256": _sha256(tflite_path),
        "inputShape": [1, args.image_size, args.image_size, 3],
        "inputColorSpace": "RGB",
        "inputNormalization": "FLOAT32_0_1",
        "outputShape": [1, args.image_size, args.image_size, 1],
        "outputSemantics": "sigmoid region probability; research only",
        "validationSelectedThreshold": threshold,
        "validationPixelDiceAtSelectedThreshold": val_dice,
        "researchOnly": True,
        "clinicalValidityEstablished": False,
        "diagnosisAllowed": False,
        "treatmentRecommendationAllowed": False,
    }
    (args.output_dir / "model-manifest.json").write_text(
        json.dumps(manifest, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    report = {
        "schema": "coronary-ai.complication-region-training-report",
        "version": 1,
        "modelVersion": args.model_version,
        "complicationType": args.complication_type,
        "region": args.region,
        "splitUnit": "patient_group_id",
        "sampleCounts": {s: len(rows) for s, rows in by_split.items()},
        "patientCounts": {s: len({r["patient_group_id"] for r in rows}) for s, rows in by_split.items()},
        "epochsCompleted": len(history.history.get("loss", [])),
        "validation": {"selectedThreshold": threshold, "pixelDice": val_dice},
        "test": test_metrics,
        "testPatientClusterBootstrap95CI": bootstrap,
        "artifactSha256": manifest["artifactSha256"],
        "researchOnly": True,
        "clinicalValidityEstablished": False,
        "diagnosisAllowed": False,
        "treatmentRecommendationAllowed": False,
        "note": "One region model only; independent reviewer masks are correlated observations, not independent patients.",
    }
    (args.output_dir / "evaluation.json").write_text(
        json.dumps(report, indent=2, sort_keys=True) + "\n", encoding="utf-8"
    )
    print(json.dumps({k: v for k, v in report.items() if k != "test"}, indent=2, sort_keys=True))
    print("Research prototype only. No clinical validation is implied.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--index", required=True, type=Path)
    parser.add_argument("--dataset-root", required=True, type=Path)
    parser.add_argument("--mask-root", required=True, type=Path)
    parser.add_argument("--complication-type", required=True, choices=sorted(COMPLICATION_REGIONS))
    parser.add_argument("--region", required=True)
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--model-version", required=True)
    parser.add_argument("--epochs", type=int, default=60)
    parser.add_argument("--batch-size", type=int, default=2)
    parser.add_argument("--image-size", type=int, default=512)
    parser.add_argument("--learning-rate", type=float, default=1e-4)
    parser.add_argument("--patience", type=int, default=10)
    parser.add_argument("--seed", type=int, default=20261215)
    parser.add_argument("--bootstrap-replicates", type=int, default=1000)
    args = parser.parse_args()
    if not math.isfinite(args.learning_rate) or args.learning_rate <= 0:
        raise ValueError("learning-rate must be finite and positive")
    if args.patience < 1 or args.bootstrap_replicates < 100:
        raise ValueError("patience must be positive and bootstrap-replicates at least 100")
    train(args)


if __name__ == "__main__":
    main()
