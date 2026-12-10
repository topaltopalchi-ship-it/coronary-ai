import argparse
import csv
import json
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

MASK_SUFFIX = "_mask.png"


def find_mask(root, image_relative):
    image_rel = Path(image_relative)
    mask_root = root / image_rel.parts[0] / "masks"
    stem = image_rel.stem.lower()
    matches = [
        p for p in mask_root.rglob("*")
        if p.is_file() and p.name.lower().endswith(MASK_SUFFIX)
        and p.name[:-len(MASK_SUFFIX)].lower() == stem
    ] if mask_root.exists() else []
    return matches[0] if len(matches) == 1 else None


def panel(path, size, mask=False):
    if path is None or not path.is_file():
        result = Image.new("RGB", size, (238, 238, 238))
        ImageDraw.Draw(result).text((8, 8), "MASK MISSING / AMBIGUOUS", fill=(150, 20, 20))
        return result
    try:
        with Image.open(path) as source:
            image = source.convert("L" if mask else "RGB")
            image.thumbnail(size, Image.Resampling.NEAREST if mask else Image.Resampling.BILINEAR)
            if image.mode != "RGB":
                image = image.convert("RGB")
            result = Image.new("RGB", size, (18, 18, 18))
            result.paste(image, ((size[0] - image.width) // 2, (size[1] - image.height) // 2))
            return result
    except (OSError, ValueError):
        result = Image.new("RGB", size, (238, 238, 238))
        ImageDraw.Draw(result).text((8, 8), "UNREADABLE", fill=(150, 20, 20))
        return result


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--data", default="data/stenosis_binary_dataset")
    parser.add_argument("--audit", default="outputs/dataset_audit/dataset_audit.json")
    parser.add_argument("--output", default="outputs/dataset_audit_review")
    parser.add_argument("--pairs-per-sheet", type=int, default=20)
    args = parser.parse_args()
    root, output = Path(args.data), Path(args.output)
    output.mkdir(parents=True, exist_ok=True)
    report = json.loads(Path(args.audit).read_text(encoding="utf-8"))
    pairs = report.get("near_duplicate_cross_split_pairs_hamming_le_3", [])

    items = []
    for index, pair in enumerate(pairs, 1):
        left, right = pair["left"], pair["right"]
        left_mask, right_mask = find_mask(root, left), find_mask(root, right)
        items.append({
            "candidate_id": f"ND-{index:04d}",
            "left_image": left,
            "left_mask": str(left_mask.relative_to(root)) if left_mask else "",
            "right_image": right,
            "right_mask": str(right_mask.relative_to(root)) if right_mask else "",
            "dhash_distance": pair.get("dhash_distance", ""),
            "manual_classification": "",
            "review_notes": "",
        })

    csv_path = output / "near_duplicate_candidates.csv"
    fields = ["candidate_id", "left_image", "left_mask", "right_image", "right_mask",
              "dhash_distance", "manual_classification", "review_notes"]
    with csv_path.open("w", newline="", encoding="utf-8-sig") as handle:
        writer = csv.DictWriter(handle, fieldnames=fields)
        writer.writeheader()
        writer.writerows(items)

    # Each candidate: original images on the top row; their paired masks below.
    panel_w, panel_h, header_h = 300, 112, 42
    candidate_w, candidate_h = panel_w * 2, header_h + panel_h * 2
    columns = 2
    per_sheet = max(columns, args.pairs_per_sheet)
    per_sheet = (per_sheet // columns) * columns
    rows_per_sheet = per_sheet // columns
    sheet_paths = []
    font = ImageFont.load_default()

    for start in range(0, len(items), per_sheet):
        batch = items[start:start + per_sheet]
        sheet = Image.new("RGB", (columns * candidate_w, rows_per_sheet * candidate_h), (250, 250, 250))
        draw = ImageDraw.Draw(sheet)
        for offset, item in enumerate(batch):
            row, col = divmod(offset, columns)
            x, y = col * candidate_w, row * candidate_h
            draw.text((x + 6, y + 4),
                      f"{item['candidate_id']} | dHash={item['dhash_distance']}",
                      fill=(10, 10, 10), font=font)
            draw.text((x + 6, y + 17), f"L: {item['left_image'][-38:]}", fill=(30, 30, 30), font=font)
            draw.text((x + panel_w + 6, y + 17), f"R: {item['right_image'][-38:]}", fill=(30, 30, 30), font=font)
            left_image, right_image = root / item["left_image"], root / item["right_image"]
            left_mask = root / item["left_mask"] if item["left_mask"] else None
            right_mask = root / item["right_mask"] if item["right_mask"] else None
            sheet.paste(panel(left_image, (panel_w, panel_h)), (x, y + header_h))
            sheet.paste(panel(right_image, (panel_w, panel_h)), (x + panel_w, y + header_h))
            sheet.paste(panel(left_mask, (panel_w, panel_h), mask=True), (x, y + header_h + panel_h))
            sheet.paste(panel(right_mask, (panel_w, panel_h), mask=True), (x + panel_w, y + header_h + panel_h))
            draw.text((x + 6, y + header_h + panel_h + 3), "LEFT MASK", fill=(255, 220, 0), font=font)
            draw.text((x + panel_w + 6, y + header_h + panel_h + 3), "RIGHT MASK", fill=(255, 220, 0), font=font)
        page = start // per_sheet + 1
        path = output / f"near_duplicate_contact_sheet_{page:02d}.jpg"
        sheet.save(path, quality=88, optimize=True)
        sheet_paths.append(path.name)

    (output / "README.txt").write_text(
        "Cross-split near-duplicate visual review\n"
        f"Candidates: {len(items)}\n"
        "Each candidate shows both source angiograms on the upper row and their uniquely "
        "matched masks on the lower row. A missing/ambiguous mask is explicitly marked. "
        "dHash distance <= 3 is a review candidate only, not proof of duplication. "
        "Use the CSV columns manual_classification and review_notes for human review.\n\n"
        "Contact sheets:\n" + "\n".join(sheet_paths) + "\n",
        encoding="utf-8",
    )
    matched = sum(bool(x["left_mask"]) + bool(x["right_mask"]) for x in items)
    print(f"NEAR_DUPLICATE_CANDIDATES={len(items)}")
    print(f"UNIQUELY_MATCHED_MASKS={matched}/{len(items) * 2}")
    print(f"CONTACT_SHEETS={len(sheet_paths)}")
    print(f"REVIEW_OUTPUT={output}")


if __name__ == "__main__":
    main()
