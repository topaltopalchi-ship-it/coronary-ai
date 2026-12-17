#!/usr/bin/env python3
"""Export the published AngioPy segmentation checkpoint to ONNX and verify parity.

This is an isolated feasibility probe. It does not modify Android app assets.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import sys
from pathlib import Path

import numpy as np
import onnx
import onnxruntime as ort
import torch
from torch import nn

WEIGHTS_MD5 = "bf893ef57adaf39cfee33b25c7c1d87b"
EXPECTED_SIZE = (1, 3, 512, 512)


def md5_file(path: Path) -> str:
    digest = hashlib.md5()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--source-dir", required=True, type=Path)
    parser.add_argument("--weights", required=True, type=Path)
    parser.add_argument("--out-dir", required=True, type=Path)
    args = parser.parse_args()

    if not args.weights.is_file():
        raise FileNotFoundError(args.weights)
    actual_md5 = md5_file(args.weights)
    if actual_md5 != WEIGHTS_MD5:
        raise RuntimeError(f"Checkpoint MD5 mismatch: {actual_md5}")

    # Match the exact vendored segmentation_models_pytorch package used by
    # AngioPy's published predict.py, rather than a newer pip implementation.
    sys.path.insert(0, str(args.source_dir.resolve()))
    from segmentation_models_pytorch import segmentation_models_pytorch as smp

    torch.manual_seed(20261217)
    torch.set_num_threads(2)

    model = smp.Unet(
        encoder_name="inceptionresnetv2",
        encoder_weights=None,
        in_channels=3,
        classes=2,
    )
    parallel_model = nn.DataParallel(model)
    state = torch.load(str(args.weights), map_location="cpu")
    if isinstance(state, dict) and "state_dict" in state and isinstance(state["state_dict"], dict):
        state = state["state_dict"]
    parallel_model.load_state_dict(state, strict=True)
    model = parallel_model.module.eval()

    # The source application resizes each selected angiography frame to 512x512.
    # Channel 0 is grayscale angiography, channel 1 marks first/last points,
    # channel 2 marks intermediate clicked points. All channels are /255.
    dummy = torch.rand(EXPECTED_SIZE, dtype=torch.float32)
    args.out_dir.mkdir(parents=True, exist_ok=True)
    onnx_path = args.out_dir / "angiopy_inceptionresnetv2_unet.onnx"

    with torch.inference_mode():
        torch_output = model(dummy).cpu().numpy()

    torch.onnx.export(
        model,
        dummy,
        str(onnx_path),
        export_params=True,
        opset_version=17,
        do_constant_folding=True,
        input_names=["angiopy_rgb_click_map"],
        output_names=["class_logits"],
        dynamic_axes=None,
    )

    graph = onnx.load(str(onnx_path))
    onnx.checker.check_model(graph)

    session = ort.InferenceSession(
        str(onnx_path),
        providers=["CPUExecutionProvider"],
    )
    ort_output = session.run(["class_logits"], {"angiopy_rgb_click_map": dummy.numpy()})[0]
    max_abs = float(np.max(np.abs(torch_output - ort_output)))
    mean_abs = float(np.mean(np.abs(torch_output - ort_output)))
    if not np.allclose(torch_output, ort_output, rtol=1e-3, atol=1e-4):
        raise RuntimeError(
            f"PyTorch/ONNX parity failed: max_abs={max_abs:.8g}, mean_abs={mean_abs:.8g}"
        )
    if not np.isfinite(ort_output).all() or ort_output.shape != (1, 2, 512, 512):
        raise RuntimeError(f"Unexpected ONNX output: shape={ort_output.shape}")

    metadata = {
        "model": "AngioPy Segmentation InceptionResNet-v2 U-Net",
        "checkpoint_md5": actual_md5,
        "input": {"name": "angiopy_rgb_click_map", "shape": list(EXPECTED_SIZE), "dtype": "float32", "range": [0, 1]},
        "input_channels": {
            "0": "grayscale angiography frame",
            "1": "first and last user-defined points",
            "2": "intermediate user-defined points",
        },
        "output": {"name": "class_logits", "shape": [1, 2, 512, 512], "meaning": "background/vessel logits; apply softmax then argmax"},
        "onnx_opset": 17,
        "onnx_bytes": onnx_path.stat().st_size,
        "parity_max_abs_error": max_abs,
        "parity_mean_abs_error": mean_abs,
        "parity": "PASS",
        "clinical_status": "research only; not validated for clinical use",
    }
    (args.out_dir / "angiopy_export_report.json").write_text(
        json.dumps(metadata, indent=2) + "\n", encoding="utf-8"
    )
    print(json.dumps(metadata, indent=2))


if __name__ == "__main__":
    main()
