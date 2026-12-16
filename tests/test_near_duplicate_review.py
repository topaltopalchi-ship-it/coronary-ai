import unittest

from scripts.review_near_duplicate_candidates import build_review_groups


class NearDuplicateReviewTests(unittest.TestCase):
    def test_groups_transitive_candidates_without_claiming_patient_identity(self):
        pairs = [
            {"left": "train/images/a.png", "right": "val/images/b.png", "dhash_distance": 1},
            {"left": "val/images/b.png", "right": "test/images/c.png", "dhash_distance": 2},
            {"left": "train/images/x.png", "right": "test/images/y.png", "dhash_distance": 3},
        ]
        groups = build_review_groups(pairs)
        self.assertEqual(len(groups), 2)
        self.assertEqual(groups[0]["member_count"], 3)
        self.assertEqual(groups[0]["review_status"], "UNREVIEWED")
        self.assertEqual(groups[0]["patient_identity"], "UNKNOWN")
        self.assertEqual(groups[0]["action"], "NO_FILES_CHANGED")

    def test_empty_candidates_return_no_groups(self):
        self.assertEqual(build_review_groups([]), [])

    def test_invalid_paths_are_rejected(self):
        with self.assertRaises(ValueError):
            build_review_groups([{"left": None, "right": "b.png", "dhash_distance": 1}])

    def test_invalid_distance_is_rejected(self):
        with self.assertRaises(ValueError):
            build_review_groups([{"left": "a.png", "right": "b.png", "dhash_distance": -1}])


if __name__ == "__main__":
    unittest.main()
