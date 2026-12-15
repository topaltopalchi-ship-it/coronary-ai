"""Fail-closed Gradio endpoint for the future coronary-specific teacher.

No medical inference is performed until a reviewed model adapter is installed.
"""
from __future__ import annotations

import hashlib
import os
import uuid
from pathlib import Path
from typing import Any

import gradio as gr
import numpy as np
from PIL import Image

try:
    import spaces
except ImportError:  # permits local contract tests without ZeroGPU
    class _Spaces:
        @staticmethod
        def GPU(*args: Any, **kwargs: Any):
            def decorate(fn):
                return fn
            return decorate
    spaces = _Spaces()


SCHEMA_VERSION = "1.0"
TASK = "VESSEL_SEGMENTATION"
LIMITATIONS = ["RESEARCH_ONLY", "NOT_FOR_CLINICAL_DECISIONS"]
MAX_IMAGE_EDGE = 2048
MAX_IMAGE_PIXELS = 4_194_304


def _error(code: str, request_id: str, message: str) -> dict[str, Any]:
    return {
        "schema_version": SCHEMA_VERSION,
        "request_id": request_id,
        "status": "ERROR",
        "error": {"code": code, "message": message},
        "limitations": LIMITATIONS,
    }


def _load_adapter():
    """Load only an explicitly configured, reviewed adapter.

    Adapter contract:
      adapter.MODEL_ID: stable model repository/name
      adapter.MODEL_REVISION: immutable commit/hash
      adapter.predict(rgb_uint8: np.ndarray) -> list[dict]
    Each returned region must use normalized x/y coordinates in [0, 1].
    """
    module_name = os.environ.get("CORONARY_MODEL_ADAPTER", "").strip()
    if not module_name:
        return None
    try:
        from importlib import import_module
        adapter = import_module(module_name)
        if not getattr(adapter, "MODEL_ID", None) or not getattr(adapter, "MODEL_REVISION", None):
            raise RuntimeError("Adapter must declare MODEL_ID and immutable MODEL_REVISION.")
        if not callable(getattr(adapter, "predict", None)):
            raise RuntimeError("Adapter must implement predict(rgb_uint8).")
        return adapter
    except Exception as exc:
        raise RuntimeError(f"Configured model adapter could not be loaded: {exc}") from exc


@spaces.GPU(duration=60)
def predict(image: Image.Image | np.ndarray | None) -> dict[str, Any]:
    request_id = str(uuid.uuid4())
    if image is None:
        return _error("INVALID_IMAGE", request_id, "No image was provided.")

    try:
        pil = image if isinstance(image, Image.Image) else Image.fromarray(np.asarray(image).astype(np.uint8))
        pil = pil.convert("RGB")
        width, height = pil.size
        if width <= 0 or height <= 0 or max(width, height) > MAX_IMAGE_EDGE:
            return _error("INVALID_IMAGE", request_id, "Image dimensions are outside the supported limit.")
        if width * height > MAX_IMAGE_PIXELS:
            return _error("INVALID_IMAGE", request_id, "Image exceeds the pixel limit.")

        rgb = np.asarray(pil, dtype=np.uint8)
        digest = hashlib.sha256(rgb.tobytes()).hexdigest()
        adapter = _load_adapter()
        if adapter is None:
            return _error(
                "MODEL_NOT_CONFIGURED",
                request_id,
                "No reviewed coronary-specific model adapter is configured. No analysis was performed.",
            )

        regions = adapter.predict(rgb)
        if not isinstance(regions, list) or not regions:
            return _error("INFERENCE_FAILED", request_id, "The model returned no valid proposal regions.")

        # Strictly validate the adapter output; do not infer or repair malformed geometry.
        for region in regions:
            if not isinstance(region, dict) or region.get("label") not in {"VESSEL_LUMEN", "LESION_REGION"}:
                return _error("INFERENCE_FAILED", request_id, "The model returned an unsupported region label.")
            if region.get("geometry") != "POLYGON":
                return _error("INFERENCE_FAILED", request_id, "Only polygon regions are supported by schema 1.0.")
            points = region.get("points")
            if not isinstance(points, list) or len(points) < 3:
                return _error("INFERENCE_FAILED", request_id, "A region has insufficient polygon points.")
            for point in points:
                if not isinstance(point, dict):
                    return _error("INFERENCE_FAILED", request_id, "Malformed polygon coordinate.")
                x, y = point.get("x"), point.get("y")
                if not isinstance(x, (int, float)) or not isinstance(y, (int, float)):
                    return _error("INFERENCE_FAILED", request_id, "Malformed polygon coordinate.")
                if not (np.isfinite(x) and np.isfinite(y) and 0 <= x <= 1 and 0 <= y <= 1):
                    return _error("INFERENCE_FAILED", request_id, "Polygon coordinate is outside [0,1].")

        return {
            "schema_version": SCHEMA_VERSION,
            "request_id": request_id,
            "task": TASK,
            "model": {"id": adapter.MODEL_ID, "version": adapter.MODEL_REVISION},
            "source": {"sha256": digest, "width": width, "height": height},
            "status": "PROPOSAL",
            "confidence": None,
            "regions": regions,
            "limitations": LIMITATIONS + ["SEGMENTATION_IS_NOT_QCA", "NOT_A_STENOSIS_PERCENTAGE"],
        }
    except Exception:
        # Avoid returning internal paths, stack traces, or image metadata to callers.
        return _error("INFERENCE_FAILED", request_id, "Inference failed; no diagnostic result is available.")


demo = gr.Interface(
    fn=predict,
    inputs=gr.Image(type="pil", label="De-identified coronary angiography frame"),
    outputs=gr.JSON(label="Research proposal envelope"),
    title="Coronary AI — Research Teacher",
    description="Fail-closed integration scaffold. No coronary model is enabled until a reviewed adapter and weights are configured. Research only.",
    api_name="predict",
)

if __name__ == "__main__":
    demo.launch()
