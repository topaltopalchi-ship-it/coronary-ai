#!/usr/bin/env python3
"""Create a non-destructive review queue for cross-split near-duplicate candidates."""
import argparse
import csv
import json
from collections import defaultdict
from pathlib import Path


class UnionFind:
    def __init__(self):
        self.parent = {}

    def find(self, item):
        self.parent.setdefault(item, item)
        if self.parent[item] != item:
            self.parent[item] = self.find(self.parent[item])
        return self.parent[item]

    def union(self, left, right):
        a, b = self.find(left), self.find(right)
        if a != b:
            self.parent[max(a, b)] = min(a, b)


def build_review_groups(pairs):
    """Return connected components; this does not prove patient identity or true duplication."""
    uf = UnionFind()
    edge_distances = defaultdict(list)
    for pair in pairs:
        left, right = pair.get("left"), pair.get("right")
        distance = pair.get("dhash_distance")
        if not isinstance(left, str) or not isinstance(right, str):
            raise ValueError("Each candidate must contain string left/right paths")
        if not isinstance(distance, int) or distance < 0:
            raise ValueError("Each candidate must contain a non-negative integer dhash_distance")
        uf.union(left, right)
        edge_distances[tuple(sorted((left, right)))].append(distance)

    components = defaultdict(set)
    for item in list(uf.parent):
        components[uf.find(item)].add(item)

    output = []
    for index, paths in enumerate(sorted(components.values(), key=lambda group: sorted(group)), 1):
        members = sorted(paths)
        edges = []
        for (left, right), distances in edge_distances.items():
            if left in paths and right in paths:
                edges.append({"left": left, "right": right, "dhash_distance": min(distances)})
        output.append({
            "candidate_group": f"NDG-{index:04d}",
            "member_count": len(members),
            "members": members,
            "candidate_edges": edges,
            "review_status": "UNREVIEWED",
            "patient_identity": "UNKNOWN",
            "action": "NO_FILES_CHANGED",
        })
    return output


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--report", default="outputs/dataset_audit/dataset_audit.json")
    parser.add_argument("--output", default="outputs/near_duplicate_review")
    args = parser.parse_args()

    report_path = Path(args.report)
    if not report_path.is_file():
        raise SystemExit(f"Audit report not found: {report_path}")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    pairs = report.get("near_duplicate_cross_split_pairs_hamming_le_3")
    if not isinstance(pairs, list):
        raise SystemExit("Audit report has no valid near-duplicate candidate list")

    groups = build_review_groups(pairs)
    out = Path(args.output)
    out.mkdir(parents=True, exist_ok=True)
    (out / "review_groups.json").write_text(
        json.dumps({
            "source_report": str(report_path),
            "candidate_pair_count": len(pairs),
            "connected_group_count": len(groups),
            "groups": groups,
            "limitations": [
                "Perceptual-hash similarity is only a review signal, not proof of duplicate images.",
                "Connected components can combine multiple images through chains of pairwise similarity.",
                "No patient identity can be inferred from these image paths.",
                "No image or mask is deleted, moved, renamed, or modified.",
            ],
        }, indent=2),
        encoding="utf-8",
    )
    with (out / "review_queue.csv").open("w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(["candidate_group", "member_count", "image_path", "review_status", "patient_identity", "action"])
        for group in groups:
            for path in group["members"]:
                writer.writerow([group["candidate_group"], group["member_count"], path, "UNREVIEWED", "UNKNOWN", "NO_FILES_CHANGED"])
    print(f"CANDIDATE_PAIRS={len(pairs)}")
    print(f"CONNECTED_REVIEW_GROUPS={len(groups)}")
    print(f"REVIEW_FILES={out / 'review_groups.json'},{out / 'review_queue.csv'}")
    print("DATA_MUTATION=NONE")


if __name__ == "__main__":
    main()
