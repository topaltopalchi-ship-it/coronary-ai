#!/usr/bin/env python3
"""Build a duplicate-aware manifest from the prior split/images + split/masks dataset.

This is for existing paired annotation masks, NOT teacher-generated pseudo-labels.
When patient/study IDs are absent, average-hash image clusters are only a leakage
mitigation proxy; they cannot prove patient-level separation.
"""
from __future__ import annotations

import argparse
import csv
import json
from pathlib import Path

import numpy as np
from PIL import Image

IMAGE_EXTS = {".png", ".jpg", ".jpeg", ".tif", ".tiff", ".bmp"}
SPLITS = ("train", "val", "test")


def average_hash(path: Path) -> int:
    with Image.open(path) as image:
        pixels = np.asarray(image.convert("L").resize((8, 8), Image.Resampling.LANCZOS), dtype=np.float32)
    median = float(np.median(pixels))
    bits = (pixels >= median).reshape(-1)
    value = 0
    for bit in bits:
        value = (value << 1) | int(bit)
    return value


def hamming(a: int, b: int) -> int:
    return (a ^ b).bit_count()


class UnionFind:
    def __init__(self, n: int):
        self.parent = list(range(n))
        self.rank = [0] * n

    def find(self, x: int) -> int:
        while self.parent[x] != x:
            self.parent[x] = self.parent[self.parent[x]]
            x = self.parent[x]
        return x

    def union(self, a: int, b: int) -> None:
        ra, rb = self.find(a), self.find(b)
        if ra == rb:
            return
        if self.rank[ra] < self.rank[rb]:
            ra, rb = rb, ra
        self.parent[rb] = ra
        if self.rank[ra] == self.rank[rb]:
            self.rank[ra] += 1


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--data-root", required=True, help="Folder containing train/val/test/{images,masks}")
    parser.add_argument("--output", required=True, help="CSV output path, kept outside the public repository")
    parser.add_argument("--hash-distance", type=int, default=5, help="Maximum 64-bit average-hash Hamming distance for grouping")
    args = parser.parse_args()
    if not 0 <= args.hash_distance <= 64:
        raise SystemExit("--hash-distance must be between 0 and 64")
    root = Path(args.data_root).resolve()
    rows = []
    missing_masks = []
    for split in SPLITS:
        image_dir, mask_dir = root / split / "images", root / split / "masks"
        if not image_dir.is_dir() or not mask_dir.is_dir():
            raise SystemExit(f"Expected folders not found: {image_dir} and {mask_dir}")
        masks = {p.stem: p for p in mask_dir.iterdir() if p.is_file()}
        for image_path in sorted(p for p in image_dir.iterdir() if p.is_file() and p.suffix.lower() in IMAGE_EXTS):
            mask_path = masks.get(image_path.stem)
            if mask_path is None:
                missing_masks.append(f"{split}/{image_path.name}")
                continue
            try:
                with Image.open(image_path) as im:
                    image_size = im.size
                    im.verify()
                with Image.open(mask_path) as mk:
                    mask_size = mk.size
                    mk.verify()
                if image_size != mask_size:
                    raise ValueError(f"image/mask dimensions differ: {image_size} vs {mask_size}")
            except Exception as exc:
                raise SystemExit(f"Invalid image/mask pair {image_path.name}: {exc}")
            rows.append({
                "split": split,
                "image_path": image_path.relative_to(root).as_posix(),
                "mask_path": mask_path.relative_to(root).as_posix(),
                "image_id": f"{split}_{image_path.stem}",
                "hash": average_hash(image_path),
            })
    if missing_masks:
        raise SystemExit(f"{len(missing_masks)} images have no same-stem mask. Examples: {missing_masks[:10]}")
    if not rows:
        raise SystemExit("No image/mask pairs found.")

    uf = UnionFind(len(rows))
    hashes = [r["hash"] for r in rows]
    # 1,497 images => about 1.1M pair comparisons; acceptable for one-time Colab prep.
    for i in range(len(rows)):
        for j in range(i + 1, len(rows)):
            if hamming(hashes[i], hashes[j]) <= args.hash_distance:
                uf.union(i, j)

    roots = {}
    for i, row in enumerate(rows):
        cluster_root = uf.find(i)
        roots.setdefault(cluster_root, []).append(i)
    for cluster_num, indices in enumerate(roots.values(), 1):
        group_id = f"image_cluster_{cluster_num:05d}"
        for idx in indices:
            rows[idx]["patient_id"] = group_id

    out = Path(args.output).resolve()
    out.parent.mkdir(parents=True, exist_ok=True)
    with out.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.DictWriter(handle, fieldnames=[
            "task", "image_path", "mask_path", "patient_id", "confidence"
        ])
        writer.writeheader()
        for row in rows:
            writer.writerow({
                "task": "stenosis",
                "image_path": row["image_path"],
                "mask_path": row["mask_path"],
                "patient_id": row["patient_id"],
                # Existing paired annotation masks are used as labels; 1.0 is a neutral
                # sample weight, not a teacher confidence score.
                "confidence": 1.0,
            })

    split_counts = {split: sum(r["split"] == split for r in rows) for split in SPLITS}
    multi = [members for members in roots.values() if len({rows[i]["split"] for i in members}) > 1]
    report = {
        "samples": len(rows),
        "samples_by_original_split": split_counts,
        "duplicate_aware_groups": len(roots),
        "groups_spanning_multiple_original_splits": len(multi),
        "largest_group_size": max(map(len, roots.values())),
        "hash_distance": args.hash_distance,
        "manifest": str(out),
        "training_ready_for_grouped_split": len(roots) >= 5,
        "important_limit": "No patient/study identifiers were present in the prior manifest. Average-hash grouping catches some duplicate/near-duplicate images but does NOT guarantee patient-level separation. Do not interpret the test score as patient-independent clinical validation.",
        "label_note": "Uses existing paired annotation masks, not teacher predictions. Confidence=1.0 is only a neutral training weight.",
    }
    print(json.dumps(report, indent=2))
    if len(roots) < 5:
        raise SystemExit("Need at least 5 duplicate-aware groups for grouped splitting.")


if __name__ == "__main__":
    main()
