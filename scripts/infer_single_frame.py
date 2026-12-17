"""Single-frame U-Net inference adapter.

This produces a segmentation mask and an anonymous frame record. It does not
calculate stenosis percentage, identify coronary anatomy, or make a diagnosis.
"""
from __future__ import annotations

from pathlib import Path

import numpy as np
from PIL import Image
import torch

from scripts.frame_analysis_contract import create_frame_record


@torch.no_grad()
def predict_single_frame(
    model,
    image_path: str | Path,
    *,
    source_image_id: str,
    model_version: str,
    threshold: float,
    device: str | torch.device = "cpu",
    output_mask_path: str | Path | None = None,
) -> dict:
    """Run exactly one image through the model and return its own frame record."""
    if not 0.0 < float(threshold) < 1.0:
        raise ValueError("threshold must be between 0 and 1; supply a validation-calibrated value")
    image_path = Path(image_path)
    with Image.open(image_path) as source:
        original_size = source.size
        image = source.convert("L").resize((512, 512), Image.Resampling.BILINEAR)

    array = np.asarray(image, dtype=np.float32).copy() / 255.0
    tensor = torch.from_numpy(array).unsqueeze(0).unsqueeze(0).to(device)
    model = model.to(device)
    model.eval()
    logits = model(tensor)
    if logits.ndim != 4 or logits.shape[0] != 1 or logits.shape[1] != 1:
        raise ValueError("Model must return one binary segmentation map for one frame")
    probabilities = torch.sigmoid(logits.float())[0, 0].cpu().numpy()
    mask = probabilities >= float(threshold)
    if output_mask_path is not None:
        mask_image = Image.fromarray((mask.astype(np.uint8) * 255), mode="L")
        mask_image = mask_image.resize(original_size, Image.Resampling.NEAREST)
        output_path = Path(output_mask_path)
        output_path.parent.mkdir(parents=True, exist_ok=True)
        mask_image.save(output_path)

    record = create_frame_record(
        source_image_id=source_image_id,
        model_version=model_version,
        analysis={
            "quality": "not_assessed",
            "task": "binary_stenosis_mask_segmentation_candidate",
            "threshold": float(threshold),
            "mask_pixel_fraction_at_512": float(mask.mean()),
            "mean_predicted_probability": float(probabilities.mean()),
            "stenosis_percentage": None,
            "artery_identity": None,
            "clinical_interpretation": "not_provided",
        },
    )
    if output_mask_path is not None:
        record["mask_output"] = str(output_mask_path)
    return record
