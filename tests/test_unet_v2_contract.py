import tempfile
import unittest
from pathlib import Path

import numpy as np
import torch
from PIL import Image

from scripts.train_stenosis_v2 import (
    StenosisDataset,
    UNetV2,
    per_image_metrics,
    soft_dice_loss,
    evaluate,
)


class UNetV2ContractTests(unittest.TestCase):
    def test_model_preserves_spatial_shape_and_single_channel(self):
        model = UNetV2().eval()
        sample = torch.rand(1, 1, 64, 64)
        with torch.no_grad():
            logits = model(sample)
        self.assertEqual(tuple(logits.shape), (1, 1, 64, 64))
        self.assertTrue(torch.isfinite(logits).all().item())

    def test_loss_is_finite_and_backpropagates(self):
        logits = torch.randn(2, 1, 64, 64, requires_grad=True)
        targets = torch.zeros_like(logits)
        targets[:, :, 20:30, 20:30] = 1
        loss = soft_dice_loss(logits, targets)
        self.assertTrue(torch.isfinite(loss).item())
        loss.backward()
        self.assertIsNotNone(logits.grad)
        self.assertTrue(torch.isfinite(logits.grad).all().item())

    def test_evaluate_separates_nonempty_and_empty_target_metrics(self):
        class ConstantLogitModel(torch.nn.Module):
            def forward(self, images):
                return torch.zeros_like(images)

        images = torch.zeros(2, 1, 8, 8)
        masks = torch.zeros_like(images)
        masks[0, :, 2:5, 2:5] = 1
        metrics = evaluate(ConstantLogitModel(), [(images, masks)], torch.device("cpu"), threshold=0.5, amp=False)

        self.assertEqual(metrics["images"], 2)
        self.assertEqual(metrics["empty_target_images"], 1)
        self.assertIsNotNone(metrics["nonempty_target_dice"])
        self.assertAlmostEqual(metrics["empty_target_image_false_alarm_rate"], 1.0, places=5)
        self.assertAlmostEqual(metrics["empty_target_pixel_false_positive_rate"], 1.0, places=5)
        self.assertIn("dice_all_images_including_empty_targets", metrics)

    def test_empty_mask_metrics_are_finite(self):
        logits = torch.full((1, 1, 8, 8), -20.0)
        targets = torch.zeros_like(logits)
        values = per_image_metrics(logits, targets, 0.5)
        for metric in values:
            self.assertTrue(torch.isfinite(metric).all().item())
        self.assertAlmostEqual(values[0].item(), 1.0, places=5)

    def test_empty_target_with_false_positive_is_not_counted_as_perfect_overlap(self):
        logits = torch.full((1, 1, 8, 8), -20.0)
        targets = torch.zeros_like(logits)
        logits[:, :, 2:4, 2:4] = 20.0
        dice, precision, recall = per_image_metrics(logits, targets, 0.5)
        self.assertAlmostEqual(dice.item(), 0.0, places=5)
        self.assertAlmostEqual(precision.item(), 0.0, places=5)
        # Recall is undefined when the reference contains no positive pixels;
        # the implementation's convention is documented by reporting empty
        # target false positives separately in evaluate().
        self.assertAlmostEqual(recall.item(), 1.0, places=5)

    def test_dataset_discovers_nested_jpeg_pairs_like_integrity_audit(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            image_dir = root / "train" / "images" / "nested"
            mask_dir = root / "train" / "masks" / "nested"
            image_dir.mkdir(parents=True)
            mask_dir.mkdir(parents=True)
            Image.fromarray(np.zeros((24, 24), dtype=np.uint8)).save(image_dir / "case.jpg")
            mask = np.zeros((24, 24), dtype=np.uint8)
            mask[5:15, 5:15] = 255
            Image.fromarray(mask).save(mask_dir / "case_mask.png")

            dataset = StenosisDataset(root, "train")
            self.assertEqual(len(dataset), 1)
            x, y = dataset[0]
            self.assertEqual(tuple(x.shape), (1, 512, 512))
            self.assertEqual(tuple(y.shape), (1, 512, 512))

    def test_dataset_resizes_image_and_mask_with_expected_interpolation(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            image_dir = root / "train" / "images"
            mask_dir = root / "train" / "masks"
            image_dir.mkdir(parents=True)
            mask_dir.mkdir(parents=True)
            image = np.zeros((32, 32), dtype=np.uint8)
            mask = np.zeros((32, 32), dtype=np.uint8)
            mask[8:24, 8:24] = 255
            Image.fromarray(image).save(image_dir / "case.png")
            Image.fromarray(mask).save(mask_dir / "case_mask.png")

            dataset = StenosisDataset(root, "train")
            x, y = dataset[0]
            self.assertEqual(tuple(x.shape), (1, 512, 512))
            self.assertEqual(tuple(y.shape), (1, 512, 512))
            self.assertTrue(set(torch.unique(y).tolist()).issubset({0.0, 1.0}))


if __name__ == "__main__":
    unittest.main()
