"""Modal deployment wrapper for the Coronary AI research teacher API.

Run from the repository root:
    modal deploy teacher_service/modal_app.py

The service intentionally fails closed with MODEL_NOT_CONFIGURED until an
approved CORONARY_MODEL_ADAPTER and verified model weights are configured.
"""
import sys

import modal

app = modal.App("coronary-ai-teacher")

image = (
    modal.Image.debian_slim(python_version="3.11")
    .pip_install_from_requirements("teacher_service/requirements-modal.txt")
    .add_local_dir("teacher_service", remote_path="/root/teacher_service")
)


@app.function(
    image=image,
    cpu=2,
    memory=4096,
    timeout=180,
    scaledown_window=120,
    max_containers=1,
    secrets=[modal.Secret.from_name("coronary-ai-teacher")],
)
@modal.asgi_app()
def teacher_api():
    # requirements-modal.txt intentionally omits Hugging Face 'spaces'.
    # app.py therefore uses its no-op GPU decorator fallback on Modal.
    sys.path.insert(0, "/root/teacher_service")
    from app import app as fastapi_application

    return fastapi_application
