import tempfile
import unittest
from pathlib import Path

from scripts.audit_cadica_structure import audit


class CadicaStructureAuditTests(unittest.TestCase):
    def make_video(self, root):
        video = root / "selectedVideos" / "p1" / "v2"
        input_dir = video / "input"
        gt_dir = video / "groundtruth"
        input_dir.mkdir(parents=True)
        gt_dir.mkdir()
        (input_dir / "frame_00001.png").write_bytes(b"frame1")
        (input_dir / "frame_00002.png").write_bytes(b"frame2")
        (video / "p1_v2_selectedFrames.txt").write_text("1\n2\n", encoding="utf-8")
        (gt_dir / "p1_v2_00001.txt").write_text("10,20,30,40,1\n", encoding="utf-8")
        return video

    def test_consistent_video_passes_and_preserves_patient_group(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.make_video(root)
            result = audit(root)
            self.assertTrue(result["structural_review_passed"])
            self.assertEqual(result["patient_count_detected"], 1)
            self.assertEqual(result["patient_ids"], ["p1"])
            self.assertEqual(result["video_count_detected"], 1)
            self.assertFalse(result["clinical_metadata_read"])
            self.assertEqual(result["box_category_semantics"], "not_parsed")

    def test_selected_frame_missing_from_input_blocks(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            video = self.make_video(root)
            (video / "p1_v2_selectedFrames.txt").write_text("1\n2\n3\n", encoding="utf-8")
            result = audit(root)
            self.assertFalse(result["structural_review_passed"])
            self.assertEqual(result["videos"][0]["selected_frames_missing_from_input"], [3])

    def test_groundtruth_frame_not_selected_blocks(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            video = self.make_video(root)
            (video / "groundtruth" / "p1_v2_00003.txt").write_text("1,2,3,4,1\n", encoding="utf-8")
            result = audit(root)
            self.assertFalse(result["structural_review_passed"])
            self.assertEqual(result["videos"][0]["groundtruth_frames_not_in_selected_list"], [3])

    def test_missing_selected_frames_file_warns_and_blocks(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            video = self.make_video(root)
            (video / "p1_v2_selectedFrames.txt").unlink()
            result = audit(root)
            self.assertFalse(result["structural_review_passed"])
            self.assertTrue(any("selectedFrames file missing" in item for item in result["warnings"]))


if __name__ == "__main__":
    unittest.main()
