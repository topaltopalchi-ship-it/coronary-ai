import numpy as np
from PIL import Image

import app


def test_missing_image_fails_closed():
    result = app.predict(None)
    assert result["status"] == "ERROR"
    assert result["error"]["code"] == "INVALID_IMAGE"
    assert "request_id" in result


def test_unconfigured_model_does_not_request_gpu(monkeypatch):
    monkeypatch.setattr(app, "MODEL_ADAPTER", None)
    called = {"gpu": False}

    def forbidden(_rgb):
        called["gpu"] = True
        raise AssertionError("GPU must not be requested without a configured model")

    monkeypatch.setattr(app, "_run_model", forbidden)
    result = app.predict(Image.new("RGB", (64, 64), "black"))

    assert result["status"] == "ERROR"
    assert result["error"]["code"] == "MODEL_NOT_CONFIGURED"
    assert called["gpu"] is False


def test_oversized_image_is_rejected_before_inference(monkeypatch):
    monkeypatch.setattr(app, "MODEL_ADAPTER", object())
    called = {"gpu": False}

    def forbidden(_rgb):
        called["gpu"] = True
        raise AssertionError("oversized input must not reach inference")

    monkeypatch.setattr(app, "_run_model", forbidden)
    result = app.predict(Image.new("RGB", (app.MAX_IMAGE_EDGE + 1, 2)))

    assert result["error"]["code"] == "INVALID_IMAGE"
    assert called["gpu"] is False


def test_valid_proposal_contains_source_provenance(monkeypatch):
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

    image = Image.new("RGB", (64, 48), "black")
    result = app.predict(image)

    assert result["status"] == "PROPOSAL"
    assert result["task"] == "VESSEL_SEGMENTATION"
    assert result["model"] == {
        "id": Adapter.MODEL_ID,
        "version": Adapter.MODEL_REVISION,
    }
    assert result["source"]["width"] == 64
    assert result["source"]["height"] == 48
    assert len(result["source"]["sha256"]) == 64
    assert result["regions"] == regions
    assert "NOT_FOR_CLINICAL_DECISIONS" in result["limitations"]


def test_invalid_model_regions_are_rejected(monkeypatch):
    class Adapter:
        MODEL_ID = "research/coronary-segmentation"
        MODEL_REVISION = "0123456789abcdef"

    monkeypatch.setattr(app, "MODEL_ADAPTER", Adapter())
    monkeypatch.setattr(
        app,
        "_run_model",
        lambda _rgb: [{
            "label": "VESSEL_LUMEN",
            "geometry": "POLYGON",
            "points": [{"x": -0.1, "y": 0.2}, {"x": 0.2, "y": 0.2}, {"x": 0.2, "y": 0.3}],
        }],
    )

    result = app.predict(Image.new("RGB", (64, 48), "black"))
    assert result["status"] == "ERROR"
    assert result["error"]["code"] == "INFERENCE_FAILED"


def test_polygon_validator_rejects_boolean_coordinates():
    regions = [{
        "label": "VESSEL_LUMEN",
        "geometry": "POLYGON",
        "points": [
            {"x": True, "y": 0.2},
            {"x": 0.2, "y": 0.2},
            {"x": 0.2, "y": 0.3},
        ],
    }]
    assert app._validate_regions(regions) is False
