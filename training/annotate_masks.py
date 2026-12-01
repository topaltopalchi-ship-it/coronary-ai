#!/usr/bin/env python3
"""Simple desktop annotator for research-only coronary segmentation masks.

Mask pixel values: 0=background, 1=vessel lumen, 2=lesion region.
Images are never uploaded; annotations are saved locally as grayscale PNG.
"""
import argparse
from pathlib import Path
import tkinter as tk
from tkinter import filedialog, messagebox

from PIL import Image, ImageDraw, ImageTk

IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".bmp", ".tif", ".tiff"}
CLASS_NAMES = {0: "Background / erase", 1: "Vessel lumen", 2: "Lesion region"}


class Annotator:
    def __init__(self, root, image_dir: Path, mask_dir: Path, brush_size: int):
        self.root = root
        self.image_dir = image_dir
        self.mask_dir = mask_dir
        self.brush_size = brush_size
        self.files = sorted(p for p in image_dir.iterdir()
                            if p.is_file() and p.suffix.lower() in IMAGE_EXTENSIONS)
        if not self.files:
            raise ValueError(f"No supported images found in {image_dir}")

        self.index = 0
        self.class_id = 1
        self.original = None
        self.mask = None
        self.undo_stack = []
        self.stroke_snapshot = None
        self.scale = 1.0
        self.offset_x = 0
        self.offset_y = 0
        self.photo = None

        root.title("CORONARY AI — Research Mask Annotator")
        root.geometry("1200x850")
        root.configure(bg="#101c33")

        toolbar = tk.Frame(root, bg="#101c33")
        toolbar.pack(fill="x", padx=10, pady=8)
        self.status = tk.Label(toolbar, fg="white", bg="#101c33",
                               font=("Arial", 11))
        self.status.pack(side="left", padx=8)

        for label, key, value in [
            ("1  Background / erase", "1", 0),
            ("2  Vessel lumen", "2", 1),
            ("3  Lesion region", "3", 2),
        ]:
            tk.Button(toolbar, text=label, command=lambda v=value: self.set_class(v),
                      bg="#263d61", fg="white", activebackground="#3478a8",
                      relief="flat", padx=10, pady=7).pack(side="left", padx=3)

        tk.Button(toolbar, text="Undo", command=self.undo, bg="#263d61",
                  fg="white", relief="flat", padx=12, pady=7).pack(side="left", padx=8)
        tk.Button(toolbar, text="Save mask", command=self.save,
                  bg="#087e8b", fg="white", relief="flat",
                  padx=14, pady=7).pack(side="left", padx=3)
        tk.Button(toolbar, text="Previous", command=self.previous,
                  bg="#263d61", fg="white", relief="flat",
                  padx=10, pady=7).pack(side="right", padx=3)
        tk.Button(toolbar, text="Next", command=self.next,
                  bg="#263d61", fg="white", relief="flat",
                  padx=10, pady=7).pack(side="right", padx=3)

        self.canvas = tk.Canvas(root, bg="#080e19", highlightthickness=0,
                                cursor="crosshair")
        self.canvas.pack(fill="both", expand=True, padx=10, pady=(0, 10))
        self.canvas.bind("<Configure>", lambda _e: self.render())
        self.canvas.bind("<ButtonPress-1>", self.begin_stroke)
        self.canvas.bind("<B1-Motion>", self.paint)
        self.canvas.bind("<ButtonRelease-1>", self.end_stroke)
        root.bind("1", lambda _e: self.set_class(0))
        root.bind("2", lambda _e: self.set_class(1))
        root.bind("3", lambda _e: self.set_class(2))
        root.bind("<Control-z>", lambda _e: self.undo())
        root.bind("<Control-s>", lambda _e: self.save())
        root.bind("<Right>", lambda _e: self.next())
        root.bind("<Left>", lambda _e: self.previous())

        self.load_current()

    def mask_path(self):
        return self.mask_dir / (self.files[self.index].stem + ".png")

    def load_current(self):
        path = self.files[self.index]
        self.original = Image.open(path).convert("RGB")
        saved = self.mask_path()
        if saved.exists():
            loaded = Image.open(saved).convert("L")
            if loaded.size != self.original.size:
                messagebox.showwarning(
                    "Mask size mismatch",
                    f"Existing mask for {path.name} has a different size. A blank mask is loaded."
                )
                self.mask = Image.new("L", self.original.size, 0)
            else:
                self.mask = loaded
        else:
            self.mask = Image.new("L", self.original.size, 0)
        self.undo_stack.clear()
        self.update_status()
        self.render()

    def update_status(self):
        self.status.config(
            text=f"{self.index + 1}/{len(self.files)}  |  {self.files[self.index].name}"
                 f"  |  Selected: {CLASS_NAMES[self.class_id]}  |  Brush: {self.brush_size}px"
        )

    def set_class(self, value):
        self.class_id = value
        self.update_status()

    def render(self):
        if self.original is None:
            return
        cw, ch = max(self.canvas.winfo_width(), 1), max(self.canvas.winfo_height(), 1)
        iw, ih = self.original.size
        self.scale = min(cw / iw, ch / ih)
        dw, dh = max(1, round(iw * self.scale)), max(1, round(ih * self.scale))
        self.offset_x, self.offset_y = (cw - dw) // 2, (ch - dh) // 2

        base = self.original.resize((dw, dh), Image.Resampling.BILINEAR).convert("RGBA")
        mask_small = self.mask.resize((dw, dh), Image.Resampling.NEAREST)
        overlay = Image.new("RGBA", (dw, dh), (0, 0, 0, 0))
        pixels = overlay.load()
        mask_pixels = mask_small.load()
        for y in range(dh):
            for x in range(dw):
                label = mask_pixels[x, y]
                if label == 1:
                    pixels[x, y] = (0, 210, 255, 95)
                elif label == 2:
                    pixels[x, y] = (255, 70, 90, 115)
        shown = Image.alpha_composite(base, overlay)
        self.photo = ImageTk.PhotoImage(shown)
        self.canvas.delete("all")
        self.canvas.create_image(self.offset_x, self.offset_y,
                                 image=self.photo, anchor="nw")

    def to_image_point(self, x, y):
        ix = int((x - self.offset_x) / self.scale)
        iy = int((y - self.offset_y) / self.scale)
        if 0 <= ix < self.original.width and 0 <= iy < self.original.height:
            return ix, iy
        return None

    def begin_stroke(self, event):
        point = self.to_image_point(event.x, event.y)
        if point is None:
            return
        self.stroke_snapshot = self.mask.copy()
        self.paint(event)

    def paint(self, event):
        if self.stroke_snapshot is None:
            return
        point = self.to_image_point(event.x, event.y)
        if point is None:
            return
        x, y = point
        draw = ImageDraw.Draw(self.mask)
        radius = max(1, self.brush_size // 2)
        draw.ellipse((x-radius, y-radius, x+radius, y+radius), fill=self.class_id)
        self.render()

    def end_stroke(self, _event):
        if self.stroke_snapshot is not None:
            self.undo_stack.append(self.stroke_snapshot)
            if len(self.undo_stack) > 30:
                self.undo_stack.pop(0)
            self.stroke_snapshot = None

    def undo(self):
        if self.undo_stack:
            self.mask = self.undo_stack.pop()
            self.render()

    def save(self):
        self.mask_dir.mkdir(parents=True, exist_ok=True)
        self.mask.save(self.mask_path(), format="PNG")
        messagebox.showinfo("Saved", f"Mask saved locally:\n{self.mask_path()}")

    def change_image(self, step):
        if self.stroke_snapshot is not None:
            self.end_stroke(None)
        self.index = (self.index + step) % len(self.files)
        self.load_current()

    def next(self):
        self.change_image(1)

    def previous(self):
        self.change_image(-1)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--images", required=True, type=Path,
                        help="Folder containing de-identified image frames")
    parser.add_argument("--masks", required=True, type=Path,
                        help="Output folder for grayscale PNG masks")
    parser.add_argument("--brush-size", type=int, default=5,
                        help="Brush diameter in source-image pixels")
    args = parser.parse_args()
    if not args.images.is_dir():
        parser.error("--images must be an existing directory")
    if args.brush_size < 1:
        parser.error("--brush-size must be at least 1")
    root = tk.Tk()
    try:
        Annotator(root, args.images, args.masks, args.brush_size)
    except Exception as exc:
        root.destroy()
        raise SystemExit(str(exc))
    root.mainloop()


if __name__ == "__main__":
    main()
