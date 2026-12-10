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


if __name__ == "__main__":
    unittest.main()
