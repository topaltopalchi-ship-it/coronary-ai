import csv
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import numpy as np
from PIL import Image


REPO_ROOT = Path(__file__).resolve().parents[1]
SCRIPT = REPO_ROOT / "scripts" / "create_near_duplicate_review.py"


class NearDuplicateReviewTests(unittest.TestCase):
    def test_creates_csv_and_contact_sheet_with_both_masks(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            data = root / "data"
            for split, name in (("train", "A.png"), ("test", "B.png")):
                image_dir = data / split / "images"
                mask_dir = data / split / "masks"
                image_dir.mkdir(parents=True)
                mask_dir.mkdir(parents=True)
                Image.fromarray(np.full((20, 30), 80, dtype=np.uint8)).save(image_dir / name)
                Image.fromarray(np.full((20, 30), 255, dtype=np.uint8)).save(
                    mask_dir / (Path(name).stem + "_mask.png")
                )

            audit_dir = root / "audit"
            audit_dir.mkdir()
            audit = audit_dir / "dataset_audit.json"
            audit.write_text(json.dumps({
                "near_duplicate_cross_split_pairs_hamming_le_3": [{
                    "left": "train/images/A.png",
                    "right": "test/images/B.png",
                    "dhash_distance": 1,
                }]
            }), encoding="utf-8")
            output = root / "review"
            subprocess.run(
                [sys.executable, str(SCRIPT), "--data", str(data), "--audit", str(audit),
                 "--output", str(output)],
                check=True, capture_output=True, text=True,
            )

            with (output / "near_duplicate_candidates.csv").open(
                newline="", encoding="utf-8-sig"
            ) as handle:
                rows = list(csv.DictReader(handle))
            self.assertEqual(len(rows), 1)
            self.assertEqual(rows[0]["left_mask"], "train/masks/A_mask.png")
            self.assertEqual(rows[0]["right_mask"], "test/masks/B_mask.png")
            self.assertTrue((output / "near_duplicate_contact_sheet_01.jpg").is_file())
            self.assertTrue((output / "README.txt").is_file())


    def test_missing_and_ambiguous_masks_are_not_silently_selected(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            data = root / "data"
            for split, names in (("train", ("A.png", "C.png")), ("test", ("B.png", "D.png"))):
                image_dir = data / split / "images"
                image_dir.mkdir(parents=True)
                for name in names:
                    Image.fromarray(np.full((20, 30), 80, dtype=np.uint8)).save(image_dir / name)

            ambiguous_dir = data / "train" / "masks"
            (ambiguous_dir / "one").mkdir(parents=True)
            (ambiguous_dir / "two").mkdir(parents=True)
            for folder in ("one", "two"):
                Image.fromarray(np.full((20, 30), 255, dtype=np.uint8)).save(
                    ambiguous_dir / folder / "A_mask.png"
                )

            d_mask_dir = data / "test" / "masks"
            d_mask_dir.mkdir(parents=True)
            Image.fromarray(np.full((20, 30), 255, dtype=np.uint8)).save(d_mask_dir / "D_mask.png")

            audit_dir = root / "audit"
            audit_dir.mkdir()
            audit = audit_dir / "dataset_audit.json"
            audit.write_text(json.dumps({
                "near_duplicate_cross_split_pairs_hamming_le_3": [
                    {"left": "train/images/A.png", "right": "test/images/B.png", "dhash_distance": 1},
                    {"left": "train/images/C.png", "right": "test/images/D.png", "dhash_distance": 2},
                ]
            }), encoding="utf-8")
            output = root / "review"
            subprocess.run(
                [sys.executable, str(SCRIPT), "--data", str(data), "--audit", str(audit),
                 "--output", str(output)],
                check=True, capture_output=True, text=True,
            )

            with (output / "near_duplicate_candidates.csv").open(
                newline="", encoding="utf-8-sig"
            ) as handle:
                rows = list(csv.DictReader(handle))

            self.assertEqual(len(rows), 2)
            self.assertEqual(rows[0]["left_image"], "train/images/A.png")
            self.assertEqual(rows[0]["left_mask"], "")
            self.assertEqual(rows[0]["right_mask"], "")
            self.assertEqual(rows[1]["left_mask"], "")
            self.assertEqual(rows[1]["right_mask"], "test/masks/D_mask.png")
            self.assertTrue((output / "near_duplicate_contact_sheet_01.jpg").is_file())
            self.assertIn("missing/ambiguous mask is explicitly marked",
                          (output / "README.txt").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
