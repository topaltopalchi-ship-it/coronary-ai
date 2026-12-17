---
title: Coronary AI Stenoz Research API
emoji: 🫀
colorFrom: red
colorTo: gray
sdk: gradio
sdk_version: 5.49.1
python_version: 3.10.13
app_file: app.py
pinned: false
---

# Coronary AI – Stenoz research API

A minimal Gradio ZeroGPU wrapper for the public Stenoz coronary angiography U-Nets.

## What it returns
- One anonymous UUID per uploaded frame.
- Candidate stenosis regions and model scores.
- Vessel segmentation mask and stenosis probability heatmap.
- No patient name, patient ID, artery name, or stenosis percentage is requested or inferred.

## Deploy
Create a **new public Space** with the Gradio SDK, then select **ZeroGPU** hardware in Space settings. Upload the files from this folder to the Space repository. The first build downloads the two public model checkpoints from `uzbtrust/stenoz-coronary-stenosis-unet`.

## API
The Gradio endpoint is exposed as `/run/analyze_frame`. Use the Space's **Use via API** page for the exact client request format.

## Privacy and limitations
Uploads are processed in memory by this app; this code does not save uploaded images or patient metadata. Hosting platform logs/retention are governed by the platform's own terms and settings. Use only anonymized research images until privacy and security review is complete.

This is research/demo software, not a medical device. The upstream model prioritizes recall and has substantial false positives; it is not validated or certified for diagnosis or treatment decisions. It does not reliably identify coronary arteries or calculate clinically validated stenosis percentages.
