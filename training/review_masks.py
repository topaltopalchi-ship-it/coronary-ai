#!/usr/bin/env python3
"""Side-by-side local review of coronary image/mask annotations.

Keys: A=accept, R=needs rework, U=clear review, Left/Right=navigate,
O=toggle overlay, 1/2=toggle lumen/lesion visibility, Ctrl+S=save log.
This is an annotation QA aid only; it does not establish clinical correctness.
"""
import argparse
import csv
from pathlib import Path
import tkinter as tk
from tkinter import messagebox

from PIL import Image, ImageTk

LABELS = {0: "background", 1: "vessel lumen", 2: "lesion region"}
COLORS = {1: (0, 210, 255, 115), 2: (255, 65, 85, 135)}


class MaskReviewer:
    def __init__(self, root, manifest: Path, review_log: Path):
        self.root = root
        self.manifest = manifest.resolve()
        self.root_dir = self.manifest.parent
        self.review_log = review_log
        self.rows = self.load_rows()
        if not self.rows:
            raise ValueError("No valid image/mask rows found in manifest")

        self.decisions = {}
        self.load_decisions()
        self.index = 0
        self.show_overlay = True
        self.show_lumen = True
        self.show_lesion = True
        self.photos = []

        root.title("CORONARY AI — Mask Quality Review (research only)")
        root.geometry("1400x900")
        root.configure(bg="#101c33")

        bar = tk.Frame(root, bg="#101c33")
        bar.pack(fill="x", padx=12, pady=10)
        self.status = tk.Label(bar, text="", fg="white", bg="#101c33",
                               font=("Arial", 11))
        self.status.pack(side="left", padx=6)

        controls = tk.Frame(root, bg="#101c33")
        controls.pack(fill="x", padx=12, pady=(0, 8))
        for label, action in [
            ("← Previous", self.previous), ("Next →", self.next),
            ("Accept (A)", lambda: self.mark("accepted")),
            ("Needs rework (R)", lambda: self.mark("rework")),
            ("Clear (U)", lambda: self.mark("unreviewed")),
            ("Save log", self.save_log),
        ]:
            tk.Button(controls, text=label, command=action, bg="#263d61",
                      fg="white", activebackground="#3478a8", relief="flat",
                      padx=12, pady=8).pack(side="left", padx=4)

        toggles = tk.Frame(root, bg="#101c33")
        toggles.pack(fill="x", padx=12, pady=(0, 8))
        for label, key, action in [
            ("Overlay (O)", "o", self.toggle_overlay),
            ("Lumen (1)", "1", self.toggle_lumen),
            ("Lesion (2)", "2", self.toggle_lesion),
        ]:
            tk.Button(toggles, text=label, command=action, bg="#174b62",
                      fg="white", relief="flat", padx=10, pady=6).pack(side="left", padx=4)

        self.canvas = tk.Canvas(root, bg="#080e19", highlightthickness=0)
        self.canvas.pack(fill="both", expand=True, padx=12, pady=(0, 12))
        self.canvas.bind("<Configure>", lambda _event: self.render())

        root.bind("<Left>", lambda _event: self.previous())
        root.bind("<Right>", lambda _event: self.next())
        root.bind("a", lambda _event: self.mark("accepted"))
        root.bind("r", lambda _event: self.mark("rework"))
        root.bind("u", lambda _event: self.mark("unreviewed"))
        root.bind("o", lambda _event: self.toggle_overlay())
        root.bind("1", lambda _event: self.toggle_lumen())
        root.bind("2", lambda _event: self.toggle_lesion())
        root.bind("<Control-s>", lambda _event: self.save_log())

        self.render()

    def load_rows(self):
        rows = []
        with self.manifest.open("r", newline="", encoding="utf-8-sig") as handle:
            reader = csv.DictReader(handle)
            required = {"split", "patient_id", "image_path", "mask_path"}
            if not reader.fieldnames or not required.issubset(reader.fieldnames):
                raise ValueError(f"Manifest requires columns: {sorted(required)}")
            for line, row in enumerate(reader, start=2):
                image = (self.root_dir / row["image_path"]).resolve()
                mask = (self.root_dir / row["mask_path"]).resolve()
                if not image.is_relative_to(self.root_dir) or not mask.is_relative_to(self.root_dir):
                    raise ValueError(f"Line {line}: paths must stay inside dataset directory")
                if not image.is_file() or not mask.is_file():
                    raise ValueError(f"Line {line}: image or mask is missing")
                with Image.open(image) as im:
                    image_size = im.size
                with Image.open(mask) as mm:
                    if mm.mode != "L" or mm.size != image_size:
                        raise ValueError(f"Line {line}: mask must be grayscale and match image dimensions")
                    values = set(mm.getdata())
                    if not values.issubset({0, 1, 2}):
                        raise ValueError(f"Line {line}: mask labels must be 0, 1, or 2")
                rows.append({
                    "split": row["split"].strip(),
                    "patient_id": row["patient_id"].strip(),
                    "image": image,
                    "mask": mask,
                })
        return rows

    def load_decisions(self):
        if not self.review_log.is_file():
            return
        with self.review_log.open("r", newline="", encoding="utf-8") as handle:
            for row in csv.DictReader(handle):
                key = row.get("image_path", "")
                value = row.get("decision", "")
                if value in {"accepted", "rework", "unreviewed"}:
                    self.decisions[key] = value

    def current(self):
        return self.rows[self.index]

    def key(self, row):
        return row["image"].relative_to(self.root_dir).as_posix()

    def mark(self, decision):
        self.decisions[self.key(self.current())] = decision
        self.save_log()
        self.next() if self.index < len(self.rows) - 1 else self.render()

    def save_log(self):
        self.review_log.parent.mkdir(parents=True, exist_ok=True)
        with self.review_log.open("w", newline="", encoding="utf-8") as handle:
            writer = csv.DictWriter(handle, fieldnames=[
                "image_path", "mask_path", "patient_id", "split", "decision"
            ])
            writer.writeheader()
            for row in self.rows:
                writer.writerow({
                    "image_path": self.key(row),
                    "mask_path": row["mask"].relative_to(self.root_dir).as_posix(),
                    "patient_id": row["patient_id"],
                    "split": row["split"],
                    "decision": self.decisions.get(self.key(row), "unreviewed"),
                })
        self.update_status()

    def update_status(self):
        row = self.current()
        counts = {name: 0 for name in ("accepted", "rework", "unreviewed")}
        for item in self.rows:
            decision = self.decisions.get(self.key(item), "unreviewed")
            counts[decision] += 1
        decision = self.decisions.get(self.key(row), "unreviewed")
        self.status.config(
            text=(f"{self.index + 1}/{len(self.rows)}  |  {row['image'].name}  |  "
                  f"Patient/group key: {row['patient_id']}  |  Split: {row['split']}  |  "
                  f"Decision: {decision}  |  "
                  f"Accepted {counts['accepted']} · Rework {counts['rework']} · "
                  f"Unreviewed {counts['unreviewed']}")
        )

    def compose_overlay(self, image, mask):
        base = image.convert("RGBA")
        overlay = Image.new("RGBA", base.size, (0, 0, 0, 0))
        src = mask.load()
        dst = overlay.load()
        for y in range(mask.height):
            for x in range(mask.width):
                label = src[x, y]
                if label == 1 and self.show_lumen:
                    dst[x, y] = COLORS[1]
                elif label == 2 and self.show_lesion:
                    dst[x, y] = COLORS[2]
        return Image.alpha_composite(base, overlay)

    def render(self):
        if not self.rows:
            return
        row = self.current()
        with Image.open(row["image"]) as im:
            original = im.convert("RGB")
        with Image.open(row["mask"]) as mm:
            mask = mm.copy()
        counts = {label: sum(1 for value in mask.getdata() if value == label)
                  for label in LABELS}
        right = self.compose_overlay(original, mask) if self.show_overlay else original.convert("RGBA")

        cw = max(self.canvas.winfo_width(), 500)
        ch = max(self.canvas.winfo_height(), 300)
        panel_w = max(1, (cw - 36) // 2)
        panel_h = max(1, ch - 50)
        scale = min(panel_w / original.width, panel_h / original.height)
        size = (max(1, round(original.width * scale)),
                max(1, round(original.height * scale)))
        left_img = original.resize(size, Image.Resampling.BILINEAR)
        right_img = right.resize(size, Image.Resampling.BILINEAR)
        self.photos = [ImageTk.PhotoImage(left_img), ImageTk.PhotoImage(right_img)]
        self.canvas.delete("all")
        x1, x2 = 12, 24 + panel_w
        y = 32
        self.canvas.create_text(x1, 10, text="Original image", fill="white", anchor="nw")
        self.canvas.create_text(x2, 10, text="Mask overlay / visibility", fill="white", anchor="nw")
        self.canvas.create_image(x1, y, image=self.photos[0], anchor="nw")
        self.canvas.create_image(x2, y, image=self.photos[1], anchor="nw")
        self.canvas.create_text(
            12, ch - 8,
            text=(f"Background: {counts[0]} px   "
                  f"Lumen: {counts[1]} px   Lesion: {counts[2]} px"),
            fill="#c8d8ec", anchor="sw"
        )
        self.update_status()

    def toggle_overlay(self):
        self.show_overlay = not self.show_overlay
        self.render()

    def toggle_lumen(self):
        self.show_lumen = not self.show_lumen
        self.render()

    def toggle_lesion(self):
        self.show_lesion = not self.show_lesion
        self.render()

    def move(self, step):
        self.index = max(0, min(len(self.rows) - 1, self.index + step))
        self.render()

    def next(self):
        self.move(1)

    def previous(self):
        self.move(-1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--manifest", required=True, type=Path)
    parser.add_argument("--review-log", type=Path, default=None)
    args = parser.parse_args()
    if not args.manifest.is_file():
        parser.error("--manifest must point to an existing CSV")
    log = args.review_log or args.manifest.with_name("mask-review.csv")
    root = tk.Tk()
    try:
        MaskReviewer(root, args.manifest, log)
    except Exception as exc:
        root.destroy()
        raise SystemExit(str(exc))
    root.mainloop()


if __name__ == "__main__":
    main()
