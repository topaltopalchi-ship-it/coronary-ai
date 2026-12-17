#!/usr/bin/env python3
"""Export and numerically verify public Stenoz checkpoints as ONNX for Android.

This is a research conversion check, not a clinical application or validation.
"""
from __future__ import annotations

import argparse
import json
from pathlib import Path

import numpy as np
import torch
import torch.nn as nn
from huggingface_hub import hf_hub_download


def cblock(cin: int, cout: int) -> nn.Sequential:
    return nn.Sequential(
        nn.Conv2d(cin, cout, 3, padding=1, bias=False),
        nn.BatchNorm2d(cout),
        nn.ReLU(inplace=True),
        nn.Conv2d(cout, cout, 3, padding=1, bias=False),
        nn.BatchNorm2d(cout),
        nn.ReLU(inplace=True),
    )


class UNet(nn.Module):
    """Layer-for-layer compatible with uzbtrust/stenoz src/unet.py."""

    def __init__(self, base: int = 32):
        super().__init__()
        b = base
        self.e1, self.e2, self.e3, self.e4 = (
            cblock(1, b), cblock(b, b * 2), cblock(b * 2, b * 4),
            cblock(b * 4, b * 8),
        )
        self.pool = nn.MaxPool2d(2)
        self.bott = cblock(b * 8, b * 16)
        self.u4, self.d4 = nn.ConvTranspose2d(b * 16, b * 8, 2, 2), cblock(b * 16, b * 8)
        self.u3, self.d3 = nn.ConvTranspose2d(b * 8, b * 4, 2, 2), cblock(b * 8, b * 4)
        self.u2, self.d2 = nn.ConvTranspose2d(b * 4, b * 2, 2, 2), cblock(b * 4, b * 2)
        self.u1, self.d1 = nn.ConvTranspose2d(b * 2, b, 2, 2), cblock(b * 2, b)
        self.out = nn.Conv2d(b, 1, 1)

    def forward(self, x: torch.Tensor) -> torch.Tensor:
        e1 = self.e1(x)
        e2 = self.e2(self.pool(e1))
        e3 = self.e3(self.pool(e2))
        e4 = self.e4(self.pool(e3))
        bo = self.bott(self.pool(e4))
        d = self.d4(torch.cat([self.u4(bo), e4], 1))
        d = self.d3(torch.cat([self.u3(d), e3], 1))
        d = self.d2(torch.cat([self.u2(d), e2], 1))
        d = self.d1(torch.cat([self.u1(d), e1], 1))
        return self.out(d)


def export_and_verify(repo_id: str, filename: str, output: Path, size: int, fallback_base: int) -> dict:
    checkpoint_path = hf_hub_download(repo_id=repo_id, filename=filename)
    checkpoint = torch.load(checkpoint_path, map_location="cpu", weights_only=False)
    base = int(checkpoint.get("base", fallback_base))
    model = UNet(base=base)
    model.load_state_dict(checkpoint["state"], strict=True)
    model.eval()

    output.parent.mkdir(parents=True, exist_ok=True)
    example = torch.zeros((1, 1, size, size), dtype=torch.float32)
    torch.onnx.export(
        model, (example,), str(output), export_params=True, opset_version=17,
        do_constant_folding=True, input_names=["grayscale_normalized"],
        output_names=["logits"],\n        dynamic_axes={"grayscale_normalized": {2: "height", 3: "width"},\n                      "logits": {2: "height", 3: "width"}},\n        dynamo=False,
    )

    import onnx
    import onnxruntime as ort
    graph = onnx.load(str(output))
    onnx.checker.check_model(graph)

    # Deterministic non-constant test input, independent of clinical images.
    rng = np.random.default_rng(20261217)
    test_input = rng.random((1, 1, size, size), dtype=np.float32)
    with torch.inference_mode():
        torch_output = model(torch.from_numpy(test_input)).cpu().numpy()
    session = ort.InferenceSession(str(output), providers=["CPUExecutionProvider"])
    onnx_output = session.run(["logits"], {"grayscale_normalized": test_input})[0]

    max_abs = float(np.max(np.abs(torch_output - onnx_output)))
    mean_abs = float(np.mean(np.abs(torch_output - onnx_output)))
    close = bool(np.allclose(torch_output, onnx_output, rtol=1e-3, atol=1e-4))
    if not close:
        raise RuntimeError(
            f"PyTorch/ONNX parity failed for {filename}: max_abs={max_abs:.8g}, "
            f"mean_abs={mean_abs:.8g}"
        )

    return {
        "source_repo": repo_id,
        "source_file": filename,
        "onnx_file": str(output),
        "base_channels": base,
        "example_input_shape": [1, 1, size, size],\n        "dynamic_spatial_dimensions": "height and width; each must be divisible by 16",
        "output": "logits; apply sigmoid to obtain per-pixel probabilities",
        "onnx_opset": 17,
        "onnx_checker": "passed",
        "pytorch_onnx_parity": "passed",
        "parity_rtol": 1e-3,
        "parity_atol": 1e-4,
        "max_absolute_difference": max_abs,
        "parity_tests": parity,
        "checkpoint_val_metric": checkpoint.get("val_f1", checkpoint.get("val_dice")),
    }


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out-dir", default="artifacts/stenoz_onnx")
    parser.add_argument("--size", type=int, default=512)
    parser.add_argument("--repo-id", default="uzbtrust/stenoz-coronary-stenosis-unet")
    args = parser.parse_args()
    if args.size != 512:
        raise SystemExit("The first Android validation target is fixed at 512x512; use --size 512.")

    out_dir = Path(args.out_dir)
    reports = [
        export_and_verify(args.repo_id, "unet_stenosis.pt", out_dir / "stenosis_unet.onnx", args.size, 32),
        export_and_verify(args.repo_id, "unet_vessel.pt", out_dir / "vessel_unet.onnx", args.size, 24),
    ]
    (out_dir / "export_manifest.json").write_text(json.dumps(reports, indent=2), encoding="utf-8")
    print(json.dumps(reports, indent=2))


if __name__ == "__main__":
    main()
