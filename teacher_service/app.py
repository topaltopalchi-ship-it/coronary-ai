"""Fail-closed Gradio endpoint for the future coronary-specific teacher.

No medical inference is performed until a reviewed model adapter is installed.
"""
from __future__ import annotations

import base64
import binascii
import hashlib
import io
import os
import secrets
import uuid
from typing import Any

from fastapi import FastAPI, Request
from fastapi.responses import JSONResponse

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
    """Load only an explicitly configured, reviewed adapter at Space startup.

    Adapter contract:
      adapter.MODEL_ID: stable model repository/name
      adapter.MODEL_REVISION: immutable commit/hash
      adapter.predict(rgb_uint8: np.ndarray) -> list[dict]

    The adapter is responsible for loading its verified weights at module
    import/startup and following the ZeroGPU model-placement requirements.
    """
    module_name = os.environ.get("CORONARY_MODEL_ADAPTER", "").strip()
    if not module_name:
        return None
    from importlib import import_module
    adapter = import_module(module_name)
    if not getattr(adapter, "MODEL_ID", None) or not getattr(adapter, "MODEL_REVISION", None):
        raise RuntimeError("Adapter must declare MODEL_ID and immutable MODEL_REVISION.")
    if not callable(getattr(adapter, "predict", None)):
        raise RuntimeError("Adapter must implement predict(rgb_uint8).")
    return adapter


try:
    MODEL_ADAPTER = _load_adapter()
    MODEL_ADAPTER_ERROR = None
except Exception as exc:
    MODEL_ADAPTER = None
    MODEL_ADAPTER_ERROR = str(exc)


def _validate_regions(regions: Any) -> bool:
    if not isinstance(regions, list) or not regions:
        return False
    for region in regions:
        if not isinstance(region, dict) or region.get("label") not in {"VESSEL_LUMEN", "LESION_REGION"}:
            return False
        if region.get("geometry") != "POLYGON":
            return False
        points = region.get("points")
        if not isinstance(points, list) or len(points) < 3:
            return False
        for point in points:
            if not isinstance(point, dict):
                return False
            x, y = point.get("x"), point.get("y")
            # bool is a subclass of int in Python; reject it explicitly.
            if isinstance(x, bool) or isinstance(y, bool):
                return False
            if not isinstance(x, (int, float)) or not isinstance(y, (int, float)):
                return False
            if not (np.isfinite(x) and np.isfinite(y) and 0 <= x <= 1 and 0 <= y <= 1):
                return False
    return True


@spaces.GPU(duration=60)
def _run_model(rgb: np.ndarray) -> list[dict[str, Any]]:
    """Only this function requests a ZeroGPU allocation."""
    if MODEL_ADAPTER is None:
        raise RuntimeError("MODEL_NOT_CONFIGURED")
    return MODEL_ADAPTER.predict(rgb)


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

        # Fail before requesting GPU time when no approved model is configured.
        if MODEL_ADAPTER is None:
            message = "No reviewed coronary-specific model adapter is configured. No analysis was performed."
            if MODEL_ADAPTER_ERROR:
                message = "The configured model adapter failed startup validation. No analysis was performed."
            return _error("MODEL_NOT_CONFIGURED", request_id, message)

        regions = _run_model(rgb)
        if not _validate_regions(regions):
            return _error("INFERENCE_FAILED", request_id, "The model returned an invalid proposal envelope.")

        return {
            "schema_version": SCHEMA_VERSION,
            "request_id": request_id,
            "task": TASK,
            "model": {"id": MODEL_ADAPTER.MODEL_ID, "version": MODEL_ADAPTER.MODEL_REVISION},
            "source": {"sha256": digest, "width": width, "height": height},
            "status": "PROPOSAL",
            "confidence": None,
            "regions": regions,
            "limitations": LIMITATIONS + ["SEGMENTATION_IS_NOT_QCA", "NOT_A_STENOSIS_PERCENTAGE"],
        }
    except Exception:
        # Avoid returning internal paths, stack traces, or image metadata to callers.
        return _error("INFERENCE_FAILED", request_id, "Inference failed; no diagnostic result is available.")



# Android REST contract. Hashes refer to the exact uploaded PNG bytes, not
# decoded pixels, so the Android client can verify the response byte-for-byte.
MAX_REQUEST_BYTES = 24 * 1024 * 1024
MAX_IMAGE_BYTES = 18 * 1024 * 1024
api = FastAPI()


@api.post("/api/v1/predict")
async def android_predict(request: Request):
    request_id = str(uuid.uuid4())
    try:
        expected_key = os.environ.get("CORONARY_TEACHER_API_KEY", "")
        authorization = request.headers.get("authorization", "")
        supplied_key = authorization.removeprefix("Bearer ").strip() if authorization.startswith("Bearer ") else ""
        if not expected_key:
            return JSONResponse(_error("AUTH_NOT_CONFIGURED", request_id, "Remote access is not configured on the server."), status_code=503)
        if not supplied_key or not secrets.compare_digest(supplied_key, expected_key):
            return JSONResponse(_error("UNAUTHORIZED", request_id, "A valid remote access token is required."), status_code=401)
        if "application/json" not in request.headers.get("content-type", "").lower():
            return JSONResponse(_error("INVALID_CONTENT_TYPE", request_id, "Content-Type must be application/json."), status_code=415)
        declared_length = request.headers.get("content-length")
        if declared_length is not None:
            try:
                if int(declared_length) > MAX_REQUEST_BYTES:
                    return JSONResponse(_error("REQUEST_TOO_LARGE", request_id, "Request exceeds the upload limit."), status_code=413)
            except ValueError:
                return JSONResponse(_error("INVALID_CONTENT_LENGTH", request_id, "Content-Length must be an integer."), status_code=400)
        body_buffer = bytearray()
        async for chunk in request.stream():
            body_buffer.extend(chunk)
            if len(body_buffer) > MAX_REQUEST_BYTES:
                body_buffer.clear()
                return JSONResponse(_error("REQUEST_TOO_LARGE", request_id, "Request exceeds the upload limit."), status_code=413)
        raw_body = bytes(body_buffer)
        body_buffer.clear()
        import json
        payload = json.loads(raw_body)
        if not isinstance(payload, dict) or payload.get("schema_version") != SCHEMA_VERSION:
            return JSONResponse(_error("SCHEMA_MISMATCH", request_id, "Unsupported request schema."), status_code=400)
        if payload.get("task") != TASK or payload.get("image_mime") != "image/png":
            return JSONResponse(_error("INVALID_REQUEST", request_id, "Unsupported task or image format."), status_code=400)
        encoded = payload.get("image_base64")
        if not isinstance(encoded, str) or not encoded:
            return JSONResponse(_error("INVALID_IMAGE", request_id, "PNG image payload is missing."), status_code=400)
        try:
            image_bytes = base64.b64decode(encoded, validate=True)
        except (binascii.Error, ValueError):
            return JSONResponse(_error("INVALID_IMAGE", request_id, "PNG payload is not valid base64."), status_code=400)
        if not image_bytes or len(image_bytes) > MAX_IMAGE_BYTES:
            return JSONResponse(_error("INVALID_IMAGE", request_id, "PNG payload is empty or too large."), status_code=413)
        digest = hashlib.sha256(image_bytes).hexdigest()
        if payload.get("source_sha256") != digest:
            return JSONResponse(_error("SOURCE_HASH_MISMATCH", request_id, "Uploaded image hash does not match the request."), status_code=400)
        try:
            with Image.open(io.BytesIO(image_bytes)) as probe:
                if probe.format != "PNG":
                    raise ValueError("not PNG")
                probe.verify()
            with Image.open(io.BytesIO(image_bytes)) as source:
                source.load()
                rgb_image = source.convert("RGB")
                width, height = rgb_image.size
                if width <= 0 or height <= 0 or max(width, height) > MAX_IMAGE_EDGE or width * height > MAX_IMAGE_PIXELS:
                    raise ValueError("dimensions outside supported limits")
                if payload.get("width") != width or payload.get("height") != height:
                    return JSONResponse(_error("DIMENSION_MISMATCH", request_id, "Declared dimensions do not match the uploaded PNG."), status_code=400)
                rgb = np.asarray(rgb_image, dtype=np.uint8)
        except Exception:
            return JSONResponse(_error("INVALID_IMAGE", request_id, "Image could not be decoded as a supported PNG."), status_code=400)

        if MODEL_ADAPTER is None:
            message = "No reviewed coronary-specific model adapter is configured. No analysis was performed."
            return JSONResponse(_error("MODEL_NOT_CONFIGURED", request_id, message), status_code=503)

        regions = _run_model(rgb)
        if not _validate_regions(regions):
            return JSONResponse(_error("INFERENCE_FAILED", request_id, "The model returned an invalid proposal envelope."), status_code=502)
        return {
            "schema_version": SCHEMA_VERSION,
            "request_id": request_id,
            "status": "PROPOSAL",
            "source_sha256": digest,
            "width": width,
            "height": height,
            "model_id": MODEL_ADAPTER.MODEL_ID,
            "model_revision": MODEL_ADAPTER.MODEL_REVISION,
            "regions": regions,
            "limitations": LIMITATIONS + ["SEGMENTATION_IS_NOT_QCA", "NOT_A_STENOSIS_PERCENTAGE"],
        }
    except Exception:
        return JSONResponse(_error("INVALID_REQUEST", request_id, "Request could not be processed; no diagnostic result is available."), status_code=400)


demo = gr.Interface(
    fn=predict,
    inputs=gr.Image(type="pil", label="De-identified coronary angiography frame"),
    outputs=gr.JSON(label="Research proposal envelope"),
    title="Coronary AI — Research Teacher",
    description="Fail-closed integration scaffold. No coronary model is enabled until a reviewed adapter and weights are configured. Research only.",
    api_name="predict",
)

app = gr.mount_gradio_app(api, demo, path="/")

if __name__ == "__main__":
    import uvicorn
    uvicorn.run(app, host="0.0.0.0", port=int(os.environ.get("PORT", "7860")) )
