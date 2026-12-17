import os
os.environ.setdefault("PYTORCH_CUDA_ALLOC_CONF", "expandable_segments:True")

# ZeroGPU must be imported before torch.
import spaces
import gradio as gr
import torch
import numpy as np
from PIL import Image
from scipy import ndimage as ndi
from huggingface_hub import hf_hub_download
from uuid import uuid4
from datetime import datetime, timezone

from unet import UNet

MODEL_REPO = "uzbtrust/stenoz-coronary-stenosis-unet"
MAX_SIDE = 2048
STENOSIS_THRESHOLD = 0.50
VESSEL_THRESHOLD = 0.50

def load_model(filename: str, default_base: int):
    path = hf_hub_download(repo_id=MODEL_REPO, filename=filename)
    checkpoint = torch.load(path, map_location="cpu", weights_only=True)
    model = UNet(base=int(checkpoint.get("base", default_base)))
    model.load_state_dict(checkpoint["state"])
    model.eval()
    model.to("cuda")
    return model, checkpoint

# Load once at startup; ZeroGPU stages module-scope CUDA models.
stenosis_model, stenosis_checkpoint = load_model("unet_stenosis.pt", 32)
vessel_model, vessel_checkpoint = load_model("unet_vessel.pt", 24)

def prepare_image(image: Image.Image):
    if image is None:
        raise gr.Error("Please upload one angiography frame.")
    gray = image.convert("L")
    width, height = gray.size
    if max(width, height) > MAX_SIDE:
        scale = MAX_SIDE / max(width, height)
        gray = gray.resize((max(1, round(width * scale)), max(1, round(height * scale))), Image.Resampling.LANCZOS)
    array = np.asarray(gray, dtype=np.float32)
    if array.ndim != 2 or min(array.shape) < 32:
        raise gr.Error("Image is too small or invalid.")
    array = (array - array.min()) / (np.ptp(array) + 1e-6)
    return array

def predict(model, array):
    height, width = array.shape
    pad_h, pad_w = (-height) % 16, (-width) % 16
    padded = np.pad(array, ((0, pad_h), (0, pad_w)), mode="reflect")
    tensor = torch.from_numpy(padded[None, None]).to("cuda")
    with torch.inference_mode():
        probability = torch.sigmoid(model(tensor))[0, 0].float().cpu().numpy()
    return probability[:height, :width]

@spaces.GPU(duration=30)
def analyze_frame(image: Image.Image):
    array = prepare_image(image)
    stenosis_prob = predict(stenosis_model, array)
    vessel_prob = predict(vessel_model, array)

    lesion_binary = stenosis_prob > STENOSIS_THRESHOLD
    labels, count = ndi.label(lesion_binary)
    detections = []
    for label_id in range(1, count + 1):
        rows, cols = np.where(labels == label_id)
        area = int(rows.size)
        if area < 40:
            continue
        detections.append({
            "center_y_px": round(float(rows.mean()), 1),
            "center_x_px": round(float(cols.mean()), 1),
            "peak_model_score": round(float(stenosis_prob[rows, cols].max()), 4),
            "area_pixels": area
        })
    detections.sort(key=lambda item: item["peak_model_score"], reverse=True)

    vessel_binary = vessel_prob > VESSEL_THRESHOLD
    vessel_labels, vessel_count = ndi.label(vessel_binary)
    if vessel_count:
        sizes = np.bincount(vessel_labels.ravel())
        keep = sizes >= 60
        keep[0] = False
        vessel_binary = keep[vessel_labels]

    result = {
        "schema_version": "1.0",
        "frame_id": str(uuid4()),
        "analysis_scope": "single_frame",
        "created_at_utc": datetime.now(timezone.utc).isoformat(),
        "model": "Stenoz ARCADE U-Net",
        "input_size_px": {"width": int(array.shape[1]), "height": int(array.shape[0])},
        "stenosis_model_score": round(float(stenosis_prob.max()), 4),
        "candidate_lesion_count": len(detections),
        "candidate_lesions": detections,
        "stenosis_threshold": STENOSIS_THRESHOLD,
        "vessel_threshold": VESSEL_THRESHOLD,
        "artery_identity": None,
        "stenosis_percentage": None,
        "clinical_interpretation": "not_provided",
        "warning": "Research output only. Candidate regions may be false positives; not for diagnosis or treatment decisions."
    }
    return result, (vessel_binary.astype(np.uint8) * 255), np.clip(stenosis_prob * 255, 0, 255).astype(np.uint8)

demo = gr.Interface(
    fn=analyze_frame,
    inputs=gr.Image(type="pil", label="Upload one anonymized coronary angiography frame"),
    outputs=[
        gr.JSON(label="Per-frame analysis (API response)"),
        gr.Image(type="numpy", label="Vessel segmentation mask"),
        gr.Image(type="numpy", label="Stenosis probability heatmap")
    ],
    title="Coronary AI – Stenoz research API",
    description="One frame per request. No patient name or patient ID is requested or stored. Research/demo only; not a medical device."
)

demo.queue(default_concurrency_limit=1).launch()
