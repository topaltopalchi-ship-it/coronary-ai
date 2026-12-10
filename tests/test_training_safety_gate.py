import unittest

from scripts.validate_dataset_for_training import evaluate_report


def clean_report():
    return {
        "manifest": {
            "exists": True,
            "patient_split_check_status": "completed_no_leakage_detected",
            "patient_level_split_check": "completed",
            "manifest_rows_unmatched": 0,
            "manifest_rows_ambiguous": 0,
            "patient_ids_appearing_in_multiple_splits": 0,
        },
        "mask_pairing": {
            split: {
                "images_without_matching_mask": 0,
                "masks_without_matching_image": 0,
                "ambiguous_duplicate_stems": 0,
            }
            for split in ("train", "val", "test")
        },
        "image_file_errors": [],
        "mask_file_errors": [],
        "image_mask_dimension_mismatches": [],
        "duplicate_image_stems": {"train": {}, "val": {}, "test": {}},
        "duplicate_mask_stems": {"train": {}, "val": {}, "test": {}},
        "exact_duplicate_groups": [],
        "near_duplicate_cross_split_pairs_hamming_le_3": [],
        "mask_quality_summary": {
            split: {"empty_masks": 0, "masks_with_more_than_two_values": 0}
            for split in ("train", "val", "test")
        },
        "split_counts": {
            "train": {"images": 1, "masks": 1},
            "val": {"images": 1, "masks": 1},
            "test": {"images": 1, "masks": 1},
        },
    }


class TrainingSafetyGateTests(unittest.TestCase):
    def test_clean_report_passes(self):
        blockers, _ = evaluate_report(clean_report())
        self.assertEqual(blockers, [])

    def test_missing_patient_identity_check_blocks_training(self):
        report = clean_report()
        report["manifest"]["patient_split_check_status"] = "not possible"
        blockers, _ = evaluate_report(report)
        self.assertTrue(any("Patient-level split check" in item for item in blockers))

    def test_patient_leakage_blocks_training(self):
        report = clean_report()
        report["manifest"]["patient_ids_appearing_in_multiple_splits"] = 2
        report["manifest"]["patient_split_check_status"] = "review_required"
        blockers, _ = evaluate_report(report)
        self.assertTrue(any("crossing dataset splits" in item for item in blockers))

    def test_cross_split_near_duplicate_candidates_block_training(self):
        report = clean_report()
        report["near_duplicate_cross_split_pairs_hamming_le_3"] = [
            {"left": "train/a.png", "right": "test/b.png", "dhash_distance": 2}
        ]
        blockers, _ = evaluate_report(report)
        self.assertTrue(any("near-duplicate candidates" in item for item in blockers))

    def test_non_binary_masks_block_training(self):
        report = clean_report()
        report["mask_quality_summary"]["train"]["masks_with_more_than_two_values"] = 1
        blockers, _ = evaluate_report(report)
        self.assertTrue(any("grayscale values" in item for item in blockers))

    def test_dimension_mismatch_blocks_training(self):
        report = clean_report()
        report["image_mask_dimension_mismatches"] = [{"image": "train/a.png", "mask": "train/a_mask.png"}]
        blockers, _ = evaluate_report(report)
        self.assertTrue(any("dimension mismatches" in item for item in blockers))


if __name__ == "__main__":
    unittest.main()
