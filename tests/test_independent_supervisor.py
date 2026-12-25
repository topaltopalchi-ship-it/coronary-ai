import os
import unittest
from unittest.mock import patch
from tools.independent_supervisor import call_reviewer, static_review, summarize_ci_runs, main

class IndependentSupervisorTests(unittest.TestCase):
    def test_training_source_requires_regression_test(self):
        findings = static_review(["training/convert_arcade_coco.py"], "")
        self.assertTrue(any("without a corresponding" in f["finding"] for f in findings))

    def test_converter_requires_focused_test(self):
        findings = static_review(["training/convert_arcade_coco.py", "tests/test_other.py"], "")
        self.assertTrue(any("test_convert_arcade_coco.py" in f["finding"] for f in findings))

    def test_dataset_artifacts_are_blocked(self):
        findings = static_review(["data/private/frame.dcm"], "")
        self.assertEqual(findings[0]["severity"], "critical")

    def test_privileged_pr_trigger_is_blocked(self):
        findings = static_review([".github/workflows/check.yml"], "diff --git a/.github/workflows/check.yml b/.github/workflows/check.yml\n+on:\n+  pull_request_target:\n")
        self.assertTrue(any("pull_request_target" in f["finding"] for f in findings))

    def test_ci_requires_all_three_workflows_to_pass(self):
        names = ["Android CI", "Training Data Smoke Test", "ARCADE COCO Integration Audit"]
        runs = [{"name": n, "status": "completed", "conclusion": "success", "created_at": "2026-12-12T00:00:00Z"} for n in names]
        self.assertEqual(summarize_ci_runs(runs)["verdict"], "PASS")
        runs[0]["conclusion"] = "cancelled"
        self.assertEqual(summarize_ci_runs(runs)["verdict"], "NEEDS_HUMAN_REVIEW")
        runs[0]["conclusion"] = "failure"
        self.assertEqual(summarize_ci_runs(runs)["verdict"], "FAIL")

    def test_test_fixture_string_does_not_trigger_workflow_guard(self):
        diff = "diff --git a/tests/test_x.py b/tests/test_x.py\n+    text = 'pull_request_target:'\n"
        self.assertEqual(static_review(["tests/test_x.py"], diff), [])

    def test_missing_credentials_never_pass(self):
        with patch.dict(os.environ, {}, clear=True):
            result = call_reviewer("diff", ["file.py"])
        self.assertEqual(result["verdict"], "NEEDS_HUMAN_REVIEW")

    def test_non_https_endpoint_never_passes(self):
        env = {"SUPERVISOR_API_KEY":"test-key","SUPERVISOR_MODEL":"test-model",
               "SUPERVISOR_API_BASE_URL":"http://example.invalid"}
        with patch.dict(os.environ, env, clear=True):
            result = call_reviewer("diff", ["file.py"])
        self.assertEqual(result["verdict"], "NEEDS_HUMAN_REVIEW")

    def test_medical_image_artifacts_are_blocked(self):
        findings = static_review(["training/stenosis/train/images/frame_001.png"], "")
        self.assertTrue(any(f["severity"] == "critical" for f in findings))

    def test_high_confidence_secret_pattern_blocks_external_review(self):
        diff = "diff --git a/app/config.py b/app/config.py\\n+TOKEN = 'ghp_" + ("A" * 36) + "'\\n"
        findings = static_review(["app/config.py"], diff)
        self.assertTrue(any("credential or private-key" in f["finding"] for f in findings))

    def test_private_key_pem_blocks_external_review(self):
        diff = "diff --git a/config.txt b/config.txt\\n+-----BEGIN PRIVATE KEY-----\\n"
        findings = static_review(["config.txt"], diff)
        self.assertTrue(any(f["severity"] == "critical" for f in findings))

    def test_main_waits_for_ci_even_when_external_reviewer_is_unconfigured(self):
        with patch("sys.argv", ["independent_supervisor.py", "--base-sha", "base", "--head-sha", "head", "--output", "unused-report.json"]), \
             patch("tools.independent_supervisor.collect_diff", return_value=(["file.py"], "diff")), \
             patch("tools.independent_supervisor.static_review", return_value=[]), \
             patch("tools.independent_supervisor.call_reviewer", return_value={
                 "verdict": "NEEDS_HUMAN_REVIEW", "findings": [],
                 "summary": "External reviewer is not configured."
             }), \
             patch("tools.independent_supervisor.check_required_ci", return_value={
                 "verdict": "NEEDS_HUMAN_REVIEW", "workflows": {}
             }) as check_ci, \
             patch("pathlib.Path.write_text"):
            self.assertEqual(main(), 2)
        check_ci.assert_called_once_with("head", wait_seconds=900)

if __name__ == "__main__":
    unittest.main()
