#!/usr/bin/env python3
"""Render one source-frame/mask overlay per independent expert mask.

This local-only review aid never merges masks or changes labels. Validate all
source, frame, and mask provenance before rendering. Outputs may contain
sensitive pixels and must remain in the approved secure environment.
"""
import argparse
import hashlib
import json
from pathlib import Path

from PIL import Image

from training.validate_complication_expert_mask_manifest import (
    _load_inventory,
    _safe_file,
    validate,
)


def _sha256(path):
    digest = hashlib.sha256()
    with Path(path).open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def render_overlays(manifest_path, inventory_path, dataset_root, mask_root, output_dir):
    manifest_path, inventory_path = Path(manifest_path), Path(inventory_path)
    root, masks_root, output_dir = (
        Path(dataset_root).resolve(), Path(mask_root).resolve(), Path(output_dir).resolve()
    )
    if output_dir == root or output_dir.is_relative_to(root):
        raise ValueError("overlay output directory must be outside source dataset root")
    if output_dir == masks_root or output_dir.is_relative_to(masks_root):
        raise ValueError("overlay output directory must be separate from mask root")
    if output_dir == manifest_path.resolve() or output_dir == inventory_path.resolve():
        raise ValueError("overlay output directory must not overwrite an input file")

    # Fail closed: no overlay is rendered unless the entire source/mask bundle validates.
    report = validate(manifest_path, inventory_path, root, masks_root)
    if not report["valid"]:
        raise ValueError("mask manifest validation failed")
    manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
    inventory = _load_inventory(inventory_path)
    output_dir.mkdir(parents=True, exist_ok=True)

    overlays = []
    for record in manifest["masks"]:
        asset = inventory[record["case_id"]]
        frame = asset["_frames"][record["frame_index"]]
        frame_path = _safe_file(root, frame["path"], "source frame")
        mask_path = _safe_file(masks_root, record["mask_file"], "mask")

        with Image.open(frame_path) as source_image:
            base = source_image.convert("RGB")
        with Image.open(mask_path) as mask_image:
            mask = mask_image.convert("L")
        if base.size != mask.size:
            raise ValueError("source/mask dimensions changed after validation")

        tint = Image.new("RGB", base.size, (255, 0, 0))
        blended = Image.blend(base, tint, 0.35)
        overlay = Image.composite(blended, base, mask)
        identity = "\0".join((
            record["mask_file"], record["mask_sha256"],
            record["source_frame_sha256"],
        ))
        filename = hashlib.sha256(identity.encode("utf-8")).hexdigest() + ".png"
        target = output_dir / filename
        overlay.save(target, format="PNG", optimize=False)
        overlays.append({
            "overlay_file": filename,
            "overlay_sha256": _sha256(target),
            "mask_file": record["mask_file"],
            "mask_sha256": record["mask_sha256"],
            "source_frame_sha256": record["source_frame_sha256"],
            "width": base.width,
            "height": base.height,
            "independentMask": True,
        })

    result = {
        "schema": "coronary-ai.complication-mask-overlay-review",
        "version": 1,
        "researchOnly": True,
        "overlayCount": len(overlays),
        "overlays": overlays,
        "expertMasksMerged": False,
        "clinicalValidityEstablished": False,
    }
    output_manifest = output_dir / "overlay-review-manifest.json"
    output_manifest.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--frame-inventory", required=True, type=Path)
    parser.add_argument("--dataset-root", required=True, type=Path)
    parser.add_argument("--mask-root", required=True, type=Path)
    parser.add_argument("--output-dir", required=True, type=Path)
    args = parser.parse_args()
    result = render_overlays(args.manifest, args.frame_inventory, args.dataset_root,
                             args.mask_root, args.output_dir)
    print(json.dumps({key: value for key, value in result.items() if key != "overlays"},
                     indent=2))


if __name__ == "__main__":
    main()
