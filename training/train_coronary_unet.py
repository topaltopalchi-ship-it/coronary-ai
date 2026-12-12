#!/usr/bin/env python3
"""Train and export a research-only coronary segmentation model for CORONARY AI."""

import argparse
import csv
import hashlib
import json
import random
from pathlib import Path

import numpy as np
import tensorflow as tf
from PIL import Image

SIZE = 512
LABELS = ["background", "vessel_lumen", "lesion_region"]
ROLES = ["background", "vessel_lumen", "lesion_region"]
VALID_SPLITS = {"train", "val", "test"}


def parse_args():
    parser = argparse.ArgumentParser()
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--review-log", required=True, type=Path,
                        help="CSV produced by review_masks.py; every sample must be accepted")
    parser.add_argument("--output-dir", required=True, type=Path)
    parser.add_argument("--epochs", type=int, default=60)
    parser.add_argument("--batch-size", type=int, default=4)
    parser.add_argument("--seed", type=int, default=42)
    parser.add_argument("--image-size", type=int, default=SIZE)
    parser.add_argument("--allow-image-level-split", action="store_true",\n                        help="Explicitly acknowledge ARCADE image-level splits; patient leakage is not auditable.")
    return parser.parse_args()


def load_review_log(path: Path, root: Path):
    decisions = {}
    with path.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        required = {"image_path", "mask_path", "decision"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ValueError(f"Review log must contain columns: {sorted(required)}")
        for line, row in enumerate(reader, start=2):
            image = (root / row["image_path"]).resolve()
            mask = (root / row["mask_path"]).resolve()
            if not image.is_relative_to(root) or not mask.is_relative_to(root):
                raise ValueError(f"Review log line {line}: paths must stay inside dataset directory")
            key = str(image)
            if key in decisions:
                raise ValueError(f"Duplicate image in review log at line {line}: {key}")
            decisions[key] = (str(mask), row["decision"].strip().lower())
    return decisions


def load_manifest(path: Path, review_log: Path, allow_image_level_split=False):
    root = path.resolve().parent
    if not review_log.is_file():
        raise FileNotFoundError(f"Review log does not exist: {review_log}")
    decisions = load_review_log(review_log.resolve(), root)
    records = []
    with path.open("r", newline="", encoding="utf-8-sig") as handle:
        reader = csv.DictReader(handle)
        required = {"split", "patient_id", "image_path", "mask_path"}
        if not reader.fieldnames or not required.issubset(reader.fieldnames):
            raise ValueError(f"CSV must contain columns: {sorted(required)}")
        for line, row in enumerate(reader, start=2):
            split = row["split"].strip().lower()
            patient = row["patient_id"].strip()
            image = (root / row["image_path"]).resolve()
            mask = (root / row["mask_path"]).resolve()
            if not image.is_relative_to(root) or not mask.is_relative_to(root):
                raise ValueError(f"Paths must stay inside dataset directory at CSV line {line}")
            if split not in VALID_SPLITS or not patient:
                raise ValueError(f"Invalid split/patient_id at CSV line {line}")
            if not image.is_file() or not mask.is_file():
                raise FileNotFoundError(f"Missing image or mask at CSV line {line}")
            with Image.open(image) as image_im, Image.open(mask) as mask_im:
                if image_im.width < 1 or image_im.height < 1:
                    raise ValueError(f"Image has invalid dimensions: {image}")
                if image_im.size != mask_im.size:
                    raise ValueError(
                        f"Image/mask dimensions differ at CSV line {line}: "
                        f"{image_im.size} vs {mask_im.size}"
                    )
                if mask_im.mode != "L":
                    raise ValueError(f"Mask must be single-channel grayscale: {mask}")
                values = set(np.unique(np.asarray(mask_im)).tolist())
                if not values.issubset({0, 1, 2}):
                    raise ValueError(f"Mask labels must be 0,1,2 only: {mask}; got {values}")
            review = decisions.get(str(image))
            if review is None:
                raise ValueError(f"No review decision for image at CSV line {line}: {image}")
            reviewed_mask, decision = review
            if reviewed_mask != str(mask):
                raise ValueError(f"Review log mask path mismatch for image at CSV line {line}")
            if decision != "accepted":
                raise ValueError(
                    f"Training blocked: {image.name} review decision is '{decision}', not 'accepted'"
                )
            records.append({
                "split": split, "patient_id": patient,
                "image": str(image), "mask": str(mask)
            })

    manifest_images = {r["image"] for r in records}
    extra_reviews = set(decisions) - manifest_images
    if extra_reviews:
        raise ValueError(f"Review log contains {len(extra_reviews)} images not present in manifest")

    by_split = {
        split: [r for r in records if r["split"] == split]
        for split in VALID_SPLITS
    }
    if any(not by_split[s] for s in VALID_SPLITS):
        raise ValueError("Manifest must contain non-empty train, val, and test splits.")
    image_level_rows = [r for r in records if r["patient_id"].startswith("ARCADE_IMAGE_LEVEL_")]
    if image_level_rows and len(image_level_rows) != len(records):
        raise ValueError("Manifest mixes image-level ARCADE grouping keys with patient IDs.")
    image_level_split = bool(image_level_rows)
    if image_level_split:
        if not allow_image_level_split:
            raise ValueError(
                "ARCADE public data has no patient/sequence IDs. "
                "Pass --allow-image-level-split only after reviewing the limitation."
            )
        for row in records:
            expected_prefix = f"ARCADE_IMAGE_LEVEL_{row['split']}_"
            if not row["patient_id"].startswith(expected_prefix):
                raise ValueError("ARCADE image-level grouping key does not match its official split.")
    else:
        patient_sets = {
            split: {r["patient_id"] for r in by_split[split]}
            for split in VALID_SPLITS
        }
        for a, b in (("train", "val"), ("train", "test"), ("val", "test")):
            overlap = patient_sets[a] & patient_sets[b]
            if overlap:
                raise ValueError(f"Patient leakage between {a} and {b}: {sorted(overlap)[:5]}")
    if len({r["image"] for r in records}) != len(records):
        raise ValueError("Duplicate image paths found in manifest.")
    return by_split


def make_dataset(records, size, batch_size, training, seed=42):
    image_paths = [r["image"] for r in records]
    mask_paths = [r["mask"] for r in records]
    ds = tf.data.Dataset.from_tensor_slices((image_paths, mask_paths))
    if training:
        ds = ds.shuffle(len(records), seed=seed, reshuffle_each_iteration=True)

    def decode(image_path, mask_path):
        image_bytes = tf.io.read_file(image_path)
        image = tf.io.decode_image(image_bytes, channels=3, expand_animations=False)
        image.set_shape([None, None, 3])
        # Match the Android preprocessor: preserve aspect ratio and center-pad
        # with black pixels instead of stretching coronary anatomy to a square.
        image = tf.image.resize_with_pad(
            tf.cast(image, tf.float32) / 255.0,
            size,
            size,
            method=tf.image.ResizeMethod.BILINEAR,
            antialias=True,
        )

        mask_bytes = tf.io.read_file(mask_path)
        mask = tf.io.decode_png(mask_bytes, channels=1, dtype=tf.uint8)
        # Keep label IDs exact; nearest-neighbor interpolation only.
        mask = tf.image.resize_with_pad(
            tf.cast(mask, tf.float32),
            size,
            size,
            method=tf.image.ResizeMethod.NEAREST_NEIGHBOR,
        )
        mask = tf.cast(mask, tf.int32)
        tf.debugging.assert_greater_equal(mask, 0)
        tf.debugging.assert_less_equal(mask, 2)
        return image, mask

    ds = ds.map(decode, num_parallel_calls=tf.data.AUTOTUNE)

    if training:
        def augment(image, mask):
            flip = tf.random.uniform(()) > 0.5
            image = tf.cond(flip, lambda: tf.image.flip_left_right(image), lambda: image)
            mask = tf.cond(flip, lambda: tf.image.flip_left_right(mask), lambda: mask)
            image = tf.image.random_brightness(image, max_delta=0.06)
            image = tf.clip_by_value(image, 0.0, 1.0)
            return image, mask
        ds = ds.map(augment, num_parallel_calls=tf.data.AUTOTUNE)

    return ds.batch(batch_size).prefetch(tf.data.AUTOTUNE)


def conv_block(x, filters):
    for _ in range(2):
        x = tf.keras.layers.Conv2D(filters, 3, padding="same", use_bias=False)(x)
        x = tf.keras.layers.BatchNormalization()(x)
        x = tf.keras.layers.Activation("relu")(x)
    return x


def build_unet(size):
    inputs = tf.keras.Input(shape=(size, size, 3), dtype=tf.float32, name="rgb_0_1")
    skips = []
    x = inputs
    for filters in (16, 32, 64, 128):
        x = conv_block(x, filters)
        skips.append(x)
        x = tf.keras.layers.MaxPooling2D()(x)
    x = conv_block(x, 256)
    for filters, skip in zip((128, 64, 32, 16), reversed(skips)):
        x = tf.keras.layers.UpSampling2D(interpolation="nearest")(x)
        x = tf.keras.layers.Concatenate()([x, skip])
        x = conv_block(x, filters)
    outputs = tf.keras.layers.Conv2D(3, 1, activation="softmax",
                                     name="class_probabilities")(x)
    return tf.keras.Model(inputs, outputs, name="coronary_unet_research")


def combined_loss(y_true, y_pred):
    y_true = tf.cast(tf.squeeze(y_true, axis=-1), tf.int32)
    ce = tf.keras.losses.sparse_categorical_crossentropy(y_true, y_pred)
    y_one_hot = tf.one_hot(y_true, depth=3)
    axes = (1, 2)
    intersection = tf.reduce_sum(y_one_hot * y_pred, axis=axes)
    denominator = tf.reduce_sum(y_one_hot + y_pred, axis=axes)
    dice = (2.0 * intersection + 1e-6) / (denominator + 1e-6)
    # Exclude background from Dice so large background regions do not dominate.
    return tf.reduce_mean(ce) + (1.0 - tf.reduce_mean(dice[:, 1:]))


def per_class_dice(model, dataset):
    intersections = np.zeros(3, dtype=np.float64)
    denominators = np.zeros(3, dtype=np.float64)
    for images, masks in dataset:
        prediction = tf.argmax(model(images, training=False), axis=-1, output_type=tf.int32)
        truth = tf.squeeze(tf.cast(masks, tf.int32), axis=-1)
        for class_id in range(3):
            p = tf.equal(prediction, class_id)
            t = tf.equal(truth, class_id)
            intersections[class_id] += float(tf.reduce_sum(tf.cast(p & t, tf.float64)))
            denominators[class_id] += float(
                tf.reduce_sum(tf.cast(p, tf.float64)) +
                tf.reduce_sum(tf.cast(t, tf.float64))
            )
    scores = {}
    for class_id, label in enumerate(LABELS):
        scores[label] = float((2 * intersections[class_id] + 1e-8) /
                              (denominators[class_id] + 1e-8))
    return scores


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    args = parse_args()
    if args.epochs < 1 or args.batch_size < 1 or args.image_size < 64:
        raise ValueError("epochs/batch-size must be positive and image-size >= 64")
    if args.image_size % 16 != 0:
        raise ValueError("image-size must be divisible by 16 for the four-level U-Net skip connections")
    random.seed(args.seed)
    np.random.seed(args.seed)
    tf.random.set_seed(args.seed)
    args.output_dir.mkdir(parents=True, exist_ok=True)

    splits = load_manifest(args.manifest, args.review_log, args.allow_image_level_split)
    image_level_split = all(r["patient_id"].startswith("ARCADE_IMAGE_LEVEL_") for rows in splits.values() for r in rows)
    print("Split unit:", "image (patient leakage not auditable)" if image_level_split else "patient")
    if not image_level_split:
        print("Patient counts:", {s: len({r["patient_id"] for r in rows}) for s, rows in splits.items()})
    print("Image counts:", {s: len(rows) for s, rows in splits.items()})

    train_ds = make_dataset(
        splits["train"], args.image_size, args.batch_size, True, seed=args.seed
    )
    val_ds = make_dataset(splits["val"], args.image_size, args.batch_size, False)
    test_ds = make_dataset(splits["test"], args.image_size, args.batch_size, False)

    model = build_unet(args.image_size)
    model.compile(
        optimizer=tf.keras.optimizers.Adam(learning_rate=1e-3),
        loss=combined_loss,
        metrics=[tf.keras.metrics.MeanIoU(
            num_classes=3, sparse_y_true=True, sparse_y_pred=False, name="mean_iou"
        )]
    )
    best_path = args.output_dir / "best_coronary_unet.keras"
    callbacks = [
        tf.keras.callbacks.ModelCheckpoint(
            best_path, monitor="val_loss", save_best_only=True, verbose=1
        ),
        tf.keras.callbacks.EarlyStopping(
            monitor="val_loss", patience=10, restore_best_weights=True
        ),
        tf.keras.callbacks.ReduceLROnPlateau(
            monitor="val_loss", factor=0.5, patience=4, min_lr=1e-6
        )
    ]
    history = model.fit(
        train_ds, validation_data=val_ds, epochs=args.epochs,
        callbacks=callbacks, verbose=1
    )
    if best_path.exists():
        model = tf.keras.models.load_model(
            best_path, custom_objects={"combined_loss": combined_loss}
        )

    # The test set is evaluated only after model selection on validation data.
    test_dice = per_class_dice(model, test_ds)
    print("Held-out test Dice (image-level; patient leakage not auditable):" if image_level_split else "Held-out patient test Dice:", json.dumps(test_dice, indent=2))

    keras_path = args.output_dir / "coronary_unet.keras"
    model.save(keras_path)
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS]
    converter.optimizations = []
    tflite_bytes = converter.convert()
    artifact_path = args.output_dir / "coronary_unet.tflite"
    artifact_path.write_bytes(tflite_bytes)

    manifest = {
        "schemaVersion": 1,
        "taskId": "coronary_frame_segmentation",
        "modelId": "coronary-unet-research",
        "version": "0.1.0",
        "artifactFileName": artifact_path.name,
        "sha256": sha256(artifact_path),
        "inputWidth": args.image_size,
        "inputHeight": args.image_size,
        "inputColorSpace": "RGB",
        "inputNormalization": "RGB_FLOAT32_0_1",
        "outputShape": [1, args.image_size, args.image_size, 3],
        "outputLabels": LABELS,
        "outputSemantics": "FLOAT32 softmax probabilities; research-only segmentation",
        "outputClassRoles": ROLES
    }
    (args.output_dir / "manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8"
    )
    report = {
        "researchOnly": True,
        "splitUnit": "image" if image_level_split else "patient",
        "patientLevelLeakageAudited": not image_level_split,
        "testGroupingKeyCount": len({r["patient_id"] for r in splits["test"]}),
        "testImageCount": len(splits["test"]),
        "testDice": test_dice,
        "epochsCompleted": len(history.history.get("loss", [])),
        "artifact": artifact_path.name,
        "artifactSha256": manifest["sha256"]
    }
    (args.output_dir / "evaluation.json").write_text(
        json.dumps(report, indent=2) + "\n", encoding="utf-8"
    )
    print(f"Exported TFLite model: {artifact_path}")
    print(f"Package manifest: {args.output_dir / 'manifest.json'}")
    print("Research prototype only. No clinical validation is implied.")


if __name__ == "__main__":
    main()
