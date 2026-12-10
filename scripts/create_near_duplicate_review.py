import argparse
import csv
import json
import math
from collections import defaultdict
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".tif", ".tiff"}
MASK_SUFFIX = "_mask.png"


def find_mask(root, image_relative):
    image_rel = Path(image_relative)
    split = image_rel.parts[0]
    image_name = image_rel.name
    stem = Path(image_name).stem.lower()
    mask_root = root / split / "masks"
    matches = [
        p for p in mask_root.rglob("*")
        if p.is_file() and p.name.lower().endswith(MASK_SUFFIX)
        and p.name[:-len(MASK_SUFFIX)].lower() == stem
    ] if mask_root.exists() else []
    return matches[0] if len(matches) == 1 else None


def load_panel(path, size=(320, 240), mask=False):
    from PIL import Image
    if path is None:
        panel = Image.new("RGB", size, (238, 238, 238))
        ImageDraw.Draw(panel).text((12, 12), "MASK NOT UNIQUELY MATCHED", fill=(150, 20, 20))
        return panel
    try:
        with Image.open(path) as source:
            image = source.convert("L" if mask else "RGB")
            image.thumbnail(size, Image.Resampling.NEAREST if mask else Image.Resampling.BILINEAR)
            canvas = Image.new("RGB", size, (18, 18, 18))
            if image.mode == "L":
                image = image.convert("RGB")
            canvas.paste(image, ((size[0] - image.width) // 2, (size[1] - image.height) // 2))
            return canvas
    except (OSError, ValueError):
        panel = Image.new("RGB", size, (238, 238, 238))
        ImageDraw.Draw(panel).text((12, 12), "UNREADABLE IMAGE", fill=(150, 20, 20))
        return panel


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

    rows = []
    for index, pair in enumerate(pairs, 1):
        left, right = pair["left"], pair["right"]
        left_mask, right_mask = find_mask(root, left), find_mask(root, right)
        rows.append({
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
    with csv_path.open("w", newline="", encoding="utf-8-sig") as handle:
        writer = csv.DictWriter(handle, fieldnames=list(rows[0]) if rows else [
            "candidate_id", "left_image", "left_mask", "right_image", "right_mask",
            "dhash_distance", "manual_classification", "review_notes"
        ])
        writer.writeheader()
        writer.writerows(rows)

    font = ImageFont.load_default()
    tile_w, tile_h, header_h = 320, 240, 56
    row_h = header_h + tile_h * 2 + 28
    cols, rows_per_sheet = 2, max(1, args.pairs_per_sheet // 2)
    per_sheet = cols * rows_per_sheet
    sheet_paths = []
    for start in range(0, len(rows), per_sheet):
        batch = rows[start:start + per_sheet]
        sheet = Image.new("RGB", (cols * tile_w, rows_per_sheet * row_h), (250, 250, 250))
        draw = ImageDraw.Draw(sheet)
        for offset, item in enumerate(batch):
            local_row, col = divmod(offset, cols)
            x, y = col * tile_w, local_row * row_h
            draw.text((x + 8, y + 6),
                      f"{item['candidate_id']} | dHash distance={item['dhash_distance']}",
                      fill=(10, 10, 10), font=font)
            draw.text((x + 8, y + 22), item["left_image"][-42:], fill=(30, 30, 30), font=font)
            draw.text((x + 8, y + 34), item["right_image"][-42:], fill=(30, 30, 30), font=font)
            left_image = root / item["left_image"]
            right_image = root / item["right_image"]
            left_mask = root / item["left_mask"] if item["left_mask"] else None
            right_mask = root / item["right_mask"] if item["right_mask"] else None
            sheet.paste(load_panel(left_image, (tile_w, tile_h)), (x, y + header_h))
            sheet.paste(load_panel(right_image, (tile_w, tile_h)), (x, y + header_h + tile_h))
            # Mask status is printed over the lower panel to avoid hiding image content.
            status = f"lower panel=right image | masks: left {'OK' if left_mask else 'MISSING/AMBIGUOUS'}, right {'OK' if right_mask else 'MISSING/AMBIGUOUS'}"
            draw.text((x + 8, y + header_h + tile_h + 4), status, fill=(255, 220, 0), font=font)
        page = start // per_sheet + 1
        path = output / f"near_duplicate_contact_sheet_{page:02d}.jpg"
        sheet.save(path, quality=88, optimize=True)
        sheet_paths.append(path.name)

    index_path = output / "README.txt"
    index_path.write_text(
        "Cross-split near-duplicate review\n"
        f"Candidates: {len(rows)}\n"
        "Each contact-sheet cell shows the left image above the right image. "
        "CSV includes the uniquely matched mask paths where available. "
        "Review the original image files and masks before classifying a pair. "
        "A dHash distance <= 3 is a candidate signal, not proof of duplication.\n\n"
        "Contact sheets:\n" + "\n".join(sheet_paths) + "\n",
        encoding="utf-8",
    )
    print(f"NEAR_DUPLICATE_CANDIDATES={len(rows)}")
    print(f"MASKS_UNIQUELY_MATCHED={sum(bool(x['left_mask']) + bool(x['right_mask']) for x in rows)}")
    print(f"CONTACT_SHEETS={len(sheet_paths)}")
    print(f"REVIEW_OUTPUT={output}")


if __name__ == "__main__":
    main()
