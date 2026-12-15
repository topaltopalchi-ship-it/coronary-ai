#!/usr/bin/env python3
"""Train a research-only multi-label frame classifier; outputs uncalibrated logits."""
import argparse
import hashlib
import json
import random
from pathlib import Path

import numpy as np
from PIL import Image

from validate_complication_training_manifest import FINDINGS, validate_manifest


def parse_args():
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--manifest", required=True, type=Path)
    p.add_argument("--output-dir", required=True, type=Path)
    p.add_argument("--epochs", type=int, default=40)
    p.add_argument("--batch-size", type=int, default=8)
    p.add_argument("--image-size", type=int, default=512)
    p.add_argument("--seed", type=int, default=42)
    return p.parse_args()


def load_rows(manifest):
    import csv
    root = manifest.resolve().parent
    with manifest.open("r", newline="", encoding="utf-8-sig") as f:
        rows = list(csv.DictReader(f))
    result = {split: [] for split in ("train", "val", "test")}
    for row in rows:
        labels = []
        for finding in FINDINGS:
            value = row[f"{finding}_label"].strip().upper()
            labels.append(1.0 if value == "PRESENT" else 0.0 if value == "ABSENT" else -1.0)
        result[row["split"].strip().lower()].append({
            "image": str((root / row["image_path"]).resolve()),
            "labels": labels,
        })
    return result


def sha256(path):
    digest = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main():
    args = parse_args()
    if args.epochs < 1 or args.batch_size < 1 or args.image_size < 64 or args.image_size % 32:
        raise ValueError("epochs/batch-size must be positive; image-size >=64 and divisible by 32")
    report = validate_manifest(args.manifest)
    if not report["passed"]:
        raise ValueError("Manifest validation failed: " + json.dumps(report["issues"]))
    rows = load_rows(args.manifest)
    random.seed(args.seed)
    np.random.seed(args.seed)

    import tensorflow as tf
    tf.random.set_seed(args.seed)
    args.output_dir.mkdir(parents=True, exist_ok=True)

    def dataset(records, training):
        paths = [r["image"] for r in records]
        labels = np.asarray([r["labels"] for r in records], dtype=np.float32)
        ds = tf.data.Dataset.from_tensor_slices((paths, labels))
        if training:
            ds = ds.shuffle(len(records), seed=args.seed, reshuffle_each_iteration=True)
        def decode(path, target):
            raw = tf.io.read_file(path)
            image = tf.io.decode_image(raw, channels=3, expand_animations=False)
            image.set_shape([None, None, 3])
            image = tf.image.resize_with_pad(
                tf.cast(image, tf.float32) / 255.0, args.image_size, args.image_size,
                method=tf.image.ResizeMethod.BILINEAR, antialias=True
            )
            return image, target
        return ds.map(decode, num_parallel_calls=tf.data.AUTOTUNE).batch(args.batch_size).prefetch(tf.data.AUTOTUNE)

    def masked_bce(y_true, logits):
        known = tf.cast(y_true >= 0.0, tf.float32)
        targets = tf.maximum(y_true, 0.0)
        loss = tf.nn.sigmoid_cross_entropy_with_logits(labels=targets, logits=logits)
        return tf.reduce_sum(loss * known) / tf.maximum(tf.reduce_sum(known), 1.0)

    inputs = tf.keras.Input((args.image_size, args.image_size, 3), name="rgb_0_1")
    x = inputs
    for filters in (24, 48, 96, 160):
        x = tf.keras.layers.Conv2D(filters, 3, strides=2, padding="same", use_bias=False)(x)
        x = tf.keras.layers.BatchNormalization()(x)
        x = tf.keras.layers.Activation("relu")(x)
        x = tf.keras.layers.SeparableConv2D(filters, 3, padding="same", activation="relu")(x)
    x = tf.keras.layers.GlobalAveragePooling2D()(x)
    x = tf.keras.layers.Dropout(0.35)(x)
    logits = tf.keras.layers.Dense(3, activation=None, name="complication_logits")(x)
    model = tf.keras.Model(inputs, logits, name="coronary_complication_multilabel_research")
    model.compile(optimizer=tf.keras.optimizers.Adam(1e-4), loss=masked_bce)

    best = args.output_dir / "best_complication_classifier.keras"
    callbacks = [
        tf.keras.callbacks.ModelCheckpoint(best, monitor="val_loss", save_best_only=True),
        tf.keras.callbacks.EarlyStopping(monitor="val_loss", patience=7, restore_best_weights=True),
        tf.keras.callbacks.ReduceLROnPlateau(monitor="val_loss", factor=0.5, patience=3, min_lr=1e-7),
    ]
    history = model.fit(
        dataset(rows["train"], True), validation_data=dataset(rows["val"], False),
        epochs=args.epochs, callbacks=callbacks, verbose=1
    )
    if best.exists():
        model = tf.keras.models.load_model(best, custom_objects={"masked_bce": masked_bce})

    # Held-out test loss is reported only after model selection on validation data.
    test_loss = float(model.evaluate(dataset(rows["test"], False), verbose=0))
    keras_path = args.output_dir / "coronary_complication_classifier.keras"
    model.save(keras_path)
    converter = tf.lite.TFLiteConverter.from_keras_model(model)
    converter.target_spec.supported_ops = [tf.lite.OpsSet.TFLITE_BUILTINS]
    tflite_path = args.output_dir / "coronary_complication_classifier.tflite"
    tflite_path.write_bytes(converter.convert())
    metadata = {
        "schemaVersion": 1,
        "taskId": "coronary_complication_multilabel_frame_classification",
        "modelId": "coronary-complication-research",
        "version": "0.1.0",
        "artifact": tflite_path.name,
        "sha256": sha256(tflite_path),
        "input": {"shape": [1, args.image_size, args.image_size, 3], "dtype": "float32", "range": [0.0, 1.0]},
        "output": {"shape": [1, 3], "dtype": "float32", "semantics": "INDEPENDENT_LOGITS", "channelOrder": list(FINDINGS)},
        "calibration": {"status": "NOT_CALIBRATED", "thresholds": None},
        "validation": {"cohortId": None, "clinicalValidation": False},
        "researchOnly": True,
        "clinicalDiagnosisEstablished": False,
        "testMaskedBinaryCrossEntropy": test_loss,
        "epochsCompleted": len(history.history.get("loss", [])),
        "trainingRows": len(rows["train"]),
        "validationRows": len(rows["val"]),
        "testRows": len(rows["test"]),
        "labelCounts": report["labelCounts"],
    }
    (args.output_dir / "model_manifest.json").write_text(json.dumps(metadata, indent=2) + "\n", encoding="utf-8")
    print(json.dumps(metadata, indent=2))
    print("WARNING: logits are uncalibrated; this artifact must not create clinical findings or treatment advice.")


if __name__ == "__main__":
    main()
