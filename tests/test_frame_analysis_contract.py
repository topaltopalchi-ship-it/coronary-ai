import unittest

from scripts.frame_analysis_contract import create_frame_record


class FrameAnalysisContractTests(unittest.TestCase):
    def test_each_frame_gets_its_own_anonymous_identifier(self):
        first = create_frame_record(
            source_image_id="image-a", model_version="unet-v2",
            analysis={"quality": "acceptable", "stenosis": []},
        )
        second = create_frame_record(
            source_image_id="image-b", model_version="unet-v2",
            analysis={"quality": "acceptable", "stenosis": []},
        )
        self.assertNotEqual(first["frame_id"], second["frame_id"])
        self.assertEqual(first["analysis_scope"], "single_frame")
        self.assertEqual(second["analysis_scope"], "single_frame")

    def test_patient_name_is_not_a_record_field(self):
        record = create_frame_record(
            source_image_id="image-a", model_version="unet-v2",
            analysis={"artery": "unknown"},
        )
        self.assertNotIn("patient_name", record)
        self.assertNotIn("patientName", record)

    def test_patient_name_is_rejected_even_when_nested(self):
        with self.assertRaisesRegex(ValueError, "Patient names"):
            create_frame_record(
                source_image_id="image-a", model_version="unet-v2",
                analysis={"details": {"patient_name": "Example"}},
            )

    def test_pseudonymous_group_is_separate_from_frame_identity(self):
        record = create_frame_record(
            source_image_id="image-a", model_version="unet-v2",
            analysis={"quality": "review_required"},
            pseudonymous_group_id="study-token-123",
        )
        self.assertIn("pseudonymous_group_id", record)
        self.assertNotEqual(record["frame_id"], record["pseudonymous_group_id"])

    def test_missing_required_fields_are_rejected(self):
        with self.assertRaises(ValueError):
            create_frame_record(source_image_id="", model_version="v1", analysis={})


if __name__ == "__main__":
    unittest.main()
