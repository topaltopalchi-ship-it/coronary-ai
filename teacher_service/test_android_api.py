import base64
import hashlib
import io

from fastapi.testclient import TestClient
from PIL import Image

import app


def _request_payload():
    image = Image.new("RGB", (64, 48), "black")
    buffer = io.BytesIO()
    image.save(buffer, format="PNG")
    png = buffer.getvalue()
    return {
        "schema_version": app.SCHEMA_VERSION,
        "task": app.TASK,
        "source_sha256": hashlib.sha256(png).hexdigest(),
        "width": 64,
        "height": 48,
        "image_mime": "image/png",
        "image_base64": base64.b64encode(png).decode("ascii"),
    }


def test_android_endpoint_rejects_hash_mismatch(monkeypatch):
    monkeypatch.setenv("CORONARY_TEACHER_API_KEY", "test-secret")
    payload = _request_payload()
    payload["source_sha256"] = "0" * 64
    response = TestClient(app.app).post("/api/v1/predict", json=payload, headers={"Authorization": "Bearer test-secret"})
    assert response.status_code == 400
    assert response.json()["error"]["code"] == "SOURCE_HASH_MISMATCH"


def test_android_endpoint_fails_closed_without_model(monkeypatch):
    monkeypatch.setenv("CORONARY_TEACHER_API_KEY", "test-secret")
    monkeypatch.setattr(app, "MODEL_ADAPTER", None)
    called = {"inference": False}

    def forbidden(_rgb):
        called["inference"] = True
        raise AssertionError("unconfigured model must not run")

    monkeypatch.setattr(app, "_run_model", forbidden)
    response = TestClient(app.app).post("/api/v1/predict", json=_request_payload(), headers={"Authorization": "Bearer test-secret"})
    assert response.status_code == 503
    assert response.json()["error"]["code"] == "MODEL_NOT_CONFIGURED"
    assert called["inference"] is False


def test_android_endpoint_returns_matching_source_provenance(monkeypatch):
    monkeypatch.setenv("CORONARY_TEACHER_API_KEY", "test-secret")
    class Adapter:
        MODEL_ID = "research/coronary-segmentation"
        MODEL_REVISION = "0123456789abcdef"

    regions = [{
        "label": "VESSEL_LUMEN",
        "geometry": "POLYGON",
        "points": [
            {"x": 0.1, "y": 0.2},
            {"x": 0.2, "y": 0.2},
            {"x": 0.2, "y": 0.3},
        ],
    }]
    monkeypatch.setattr(app, "MODEL_ADAPTER", Adapter())
    monkeypatch.setattr(app, "_run_model", lambda _rgb: regions)
    payload = _request_payload()

    response = TestClient(app.app).post("/api/v1/predict", json=payload, headers={"Authorization": "Bearer test-secret"})
    result = response.json()
    assert response.status_code == 200
    assert result["status"] == "PROPOSAL"
    assert result["source_sha256"] == payload["source_sha256"]
    assert result["width"] == payload["width"]
    assert result["height"] == payload["height"]
    assert result["model_id"] == Adapter.MODEL_ID
    assert result["model_revision"] == Adapter.MODEL_REVISION
    assert result["regions"] == regions



def test_android_endpoint_requires_bearer_token(monkeypatch):
    monkeypatch.setenv("CORONARY_TEACHER_API_KEY", "test-secret")
    response = TestClient(app.app).post("/api/v1/predict", json=_request_payload())
    assert response.status_code == 401
    assert response.json()["error"]["code"] == "UNAUTHORIZED"



def test_android_endpoint_rejects_non_json_content_type(monkeypatch):
    monkeypatch.setenv("CORONARY_TEACHER_API_KEY", "test-secret")
    response = TestClient(app.app).post(
        "/api/v1/predict",
        content=b"{}",
        headers={"Authorization": "Bearer test-secret", "Content-Type": "text/plain"},
    )
    assert response.status_code == 415
    assert response.json()["error"]["code"] == "INVALID_CONTENT_TYPE"


def test_android_endpoint_rejects_oversized_declared_body(monkeypatch):
    monkeypatch.setenv("CORONARY_TEACHER_API_KEY", "test-secret")
    response = TestClient(app.app).post(
        "/api/v1/predict",
        content=b"{}",
        headers={
            "Authorization": "Bearer test-secret",
            "Content-Type": "application/json",
            "Content-Length": str(app.MAX_REQUEST_BYTES + 1),
        },
    )
    assert response.status_code == 413
    assert response.json()["error"]["code"] == "REQUEST_TOO_LARGE"


def test_maximum_png_fits_inside_json_request_limit():
    # Base64 expands 18 MiB of PNG bytes to 24 MiB before JSON field overhead.
    encoded_png_bytes = 4 * ((app.MAX_IMAGE_BYTES + 2) // 3)
    json_field_overhead_budget = 1024
    assert encoded_png_bytes + json_field_overhead_budget <= app.MAX_REQUEST_BYTES
