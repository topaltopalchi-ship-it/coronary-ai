import tempfile
import unittest
from pathlib import Path

import torch
from PIL import Image

from scripts.infer_single_frame import predict_single_frame


class ConstantSegmentationModel(torch.nn.Module):
    def forward(self, images):
        return torch.zeros((images.shape[0], 1, 512, 512), device=images.device)


class SingleFrameInferenceTests(unittest.TestCase):
    def test_one_image_produces_one_anonymous_record_and_mask(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            image_path = root / "frame.png"
            mask_path = root / "predicted-mask.png"
            Image.new("L", (80, 60), color=120).save(image_path)

            result = predict_single_frame(
                ConstantSegmentationModel(),
                image_path,
                source_image_id="source-frame-001",
                model_version="unet-v2-test",
                threshold=0.5,
                output_mask_path=mask_path,
            )

            self.assertEqual(result["analysis_scope"], "single_frame")
            self.assertEqual(result["source_image_id"], "source-frame-001")
            self.assertNotIn("patient_name", result)
            self.assertTrue(mask_path.is_file())
            self.assertIsNone(result["analysis"]["stenosis_percentage"])
            self.assertIsNone(result["analysis"]["artery_identity"])

    def test_invalid_threshold_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            image_path = Path(directory) / "frame.png"
            Image.new("L", (20, 20), color=100).save(image_path)
            with self.assertRaises(ValueError):
                predict_single_frame(
                    ConstantSegmentationModel(),
                    image_path,
                    source_image_id="source-frame-002",
                    model_version="unet-v2-test",
                    threshold=1.0,
                )


if __name__ == "__main__":
    unittest.main()
