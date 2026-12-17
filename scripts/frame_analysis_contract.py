"""Frame-level result contract for independent coronary angiography analysis.

This module defines result records only; it does not perform medical inference.
"""
from __future__ import annotations

from copy import deepcopy
from datetime import datetime, timezone
from uuid import uuid4


_FORBIDDEN_KEYS = {"patient_name", "patientname", "patient_full_name", "name_of_patient"}


def _reject_patient_names(value, path="analysis"):
    if isinstance(value, dict):
        for key, child in value.items():
            normalized = str(key).strip().lower().replace("-", "_").replace(" ", "_")
            compact = normalized.replace("_", "")
            if normalized in _FORBIDDEN_KEYS or compact in {"patientname", "patientfullname", "nameofpatient"}:
                raise ValueError(f"Patient names must not be stored in frame results ({path}.{key})")
            _reject_patient_names(child, f"{path}.{key}")
    elif isinstance(value, (list, tuple)):
        for index, child in enumerate(value):
            _reject_patient_names(child, f"{path}[{index}]")


def create_frame_record(
    *,
    source_image_id: str,
    model_version: str,
    analysis: dict,
    frame_id: str | None = None,
    pseudonymous_group_id: str | None = None,
) -> dict:
    """Create one independent, anonymous record for exactly one input frame."""
    if not isinstance(source_image_id, str) or not source_image_id.strip():
        raise ValueError("source_image_id must be a non-empty string")
    if not isinstance(model_version, str) or not model_version.strip():
        raise ValueError("model_version must be a non-empty string")
    if not isinstance(analysis, dict):
        raise ValueError("analysis must be a dictionary")
    if frame_id is not None and (not isinstance(frame_id, str) or not frame_id.strip()):
        raise ValueError("frame_id must be a non-empty string when supplied")
    if pseudonymous_group_id is not None and (
        not isinstance(pseudonymous_group_id, str) or not pseudonymous_group_id.strip()
    ):
        raise ValueError("pseudonymous_group_id must be a non-empty string when supplied")

    _reject_patient_names(analysis)
    record = {
        "schema_version": "1.0",
        "frame_id": frame_id or str(uuid4()),
        "source_image_id": source_image_id.strip(),
        "model_version": model_version.strip(),
        "analysis_scope": "single_frame",
        "created_at_utc": datetime.now(timezone.utc).isoformat(),
        "analysis": deepcopy(analysis),
    }
    if pseudonymous_group_id is not None:
        record["pseudonymous_group_id"] = pseudonymous_group_id.strip()
    return record
