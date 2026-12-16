"""Connectivity smoke test using a generated synthetic PNG (never patient data).

Usage:
  CORONARY_TEACHER_BASE_URL=https://... CORONARY_TEACHER_API_KEY=... \
    python teacher_service/smoke_test_modal.py
"""
import base64
import hashlib
import json
import os
import sys
import urllib.error
import urllib.request
from io import BytesIO

from PIL import Image


def main() -> int:
    base_url = os.environ.get("CORONARY_TEACHER_BASE_URL", "").rstrip("/")
    token = os.environ.get("CORONARY_TEACHER_API_KEY", "")
    if not base_url.startswith("https://") or not token:
        print("Set HTTPS CORONARY_TEACHER_BASE_URL and CORONARY_TEACHER_API_KEY.", file=sys.stderr)
        return 2

    buffer = BytesIO()
    Image.new("RGB", (64, 48), (0, 0, 0)).save(buffer, format="PNG")
    png = buffer.getvalue()
    digest = hashlib.sha256(png).hexdigest()
    payload = {
        "schema_version": "1.0",
        "task": "VESSEL_SEGMENTATION",
        "source_sha256": digest,
        "width": 64,
        "height": 48,
        "image_mime": "image/png",
        "image_base64": base64.b64encode(png).decode("ascii"),
    }
    request = urllib.request.Request(
        base_url + "/api/v1/predict",
        data=json.dumps(payload).encode("utf-8"),
        headers={
            "Authorization": "Bearer " + token,
            "Content-Type": "application/json",
            "Accept": "application/json",
        },
        method="POST",
    )
    try:
        with urllib.request.urlopen(request, timeout=90) as response:
            result = json.loads(response.read().decode("utf-8"))
            if response.status != 200:
                print("Unexpected HTTP status:", response.status, result)
                return 1
    except urllib.error.HTTPError as error:
        result = json.loads(error.read().decode("utf-8"))
        code = result.get("error", {}).get("code")
        if error.code == 503 and code == "MODEL_NOT_CONFIGURED":
            print("PASS: HTTPS route and bearer authentication work; model is not installed yet.")
            return 0
        print("FAIL: HTTP", error.code, result)
        return 1
    except Exception as error:
        print("FAIL: request could not reach the service:", type(error).__name__, str(error))
        return 1

    required = ("model_id", "model_revision", "regions", "source_sha256", "width", "height")
    if result.get("status") != "PROPOSAL" or any(key not in result for key in required):
        print("FAIL: response is missing required provenance fields:", result)
        return 1
    if result["source_sha256"] != digest or result["width"] != 64 or result["height"] != 48:
        print("FAIL: response provenance does not match the synthetic source.")
        return 1
    print("PASS: authenticated synthetic-image request returned a provenance-matched proposal.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
