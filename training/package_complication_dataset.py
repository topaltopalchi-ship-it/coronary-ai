#!/usr/bin/env python3
"""Create a metadata-only, integrity-checked research annotation bundle."""

import argparse
import hashlib
import json
from pathlib import Path
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

from training.validate_complication_dataset import validate, validate_export_manifest


def _sha256(payload):
    return hashlib.sha256(payload).hexdigest()


def create_bundle(csv_path, export_manifest_path, output_path):
    csv_path = Path(csv_path)
    export_manifest_path = Path(export_manifest_path)
    output_path = Path(output_path)
    resolved_output = output_path.resolve()
    if resolved_output in {csv_path.resolve(), export_manifest_path.resolve()}:
        raise ValueError("Bundle output must not overwrite an input file.")

    structural = validate(csv_path)
    integrity = validate_export_manifest(csv_path, export_manifest_path, structural)
    if not structural.get("passed"):
        raise ValueError("CSV structural validation failed: " + "; ".join(structural.get("issues", [])))
    if not integrity.get("passed"):
        raise ValueError("Export manifest validation failed: " + "; ".join(integrity.get("issues", [])))

    csv_bytes = csv_path.read_bytes()
    sidecar_bytes = export_manifest_path.read_bytes()
    validation_report = {
        **structural,
        "exportManifestValidation": integrity,
        "researchOnly": True,
        "clinicalValidityEstablished": False,
    }
    report_bytes = (json.dumps(validation_report, sort_keys=True, indent=2) + "\n").encode("utf-8")

    members = {
        "complication-annotations.csv": csv_bytes,
        "export-manifest.json": sidecar_bytes,
        "validation-report.json": report_bytes,
    }
    index = {
        "bundleSchema": "coronary-ai.complication-dataset-bundle",
        "bundleVersion": 1,
        "files": {
            name: {"byteLength": len(payload), "sha256": _sha256(payload)}
            for name, payload in sorted(members.items())
        },
        "metadataOnly": True,
        "sourceImageBytesIncluded": False,
        "deidentificationIndependentlyVerified": False,
        "clinicalValidityEstablished": False,
        "researchOnly": True,
    }
    members["bundle-index.json"] = (
        json.dumps(index, sort_keys=True, indent=2) + "\n"
    ).encode("utf-8")

    output_path.parent.mkdir(parents=True, exist_ok=True)
    with ZipFile(output_path, "w") as archive:
        for name, payload in sorted(members.items()):
            info = ZipInfo(name, date_time=(1980, 1, 1, 0, 0, 0))
            info.compress_type = ZIP_DEFLATED
            info.external_attr = 0o600 << 16
            archive.writestr(info, payload)
    return index


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--csv", type=Path, required=True)
    parser.add_argument("--export-manifest", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    index = create_bundle(args.csv, args.export_manifest, args.output)
    print(json.dumps({
        "passed": True,
        "output": str(args.output),
        "bundleVersion": index["bundleVersion"],
        "memberCount": len(index["files"]) + 1,
        "clinicalValidityEstablished": False,
    }, indent=2))


if __name__ == "__main__":
    main()
