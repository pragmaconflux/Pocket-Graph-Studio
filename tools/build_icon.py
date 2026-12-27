"""
Draw the Pocket Graph Studio icon as PNG files.

    python tools/build_icon.py

The installed app uses the vector in res/drawable/pocket_nodes.xml. These PNGs
are the same drawing for the README, the guide and the fallback launcher files.
Keep the numbers here matched to that vector: a 108 unit canvas, of which a
launcher shows the middle 72.
"""

import os
from PIL import Image, ImageDraw

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")
INK, BLUE, WHITE = "#151B23", "#94BEFF", "#F0F5FF"
BOXES = [((28, 29, 47, 46), BLUE), ((28, 62, 47, 79), BLUE), ((62, 43, 81, 65), WHITE)]
CURVES = [((40, 37), (58, 37), (49, 54), (67, 54)), ((40, 71), (58, 71), (49, 54), (67, 54))]
SS = 4


def draw(px, corner=0.0, full=False, background=True, nodes=True):
    """corner is a share of the width. full keeps all 108 units, for adaptive layers."""
    n = px * SS
    start, span = (0, 108) if full else (18, 72)
    k = n / span
    at = lambda v: (v - start) * k
    im = Image.new("RGBA", (n, n), INK if background else (0, 0, 0, 0))
    d = ImageDraw.Draw(im)
    if nodes:
        for a, b, c, e in CURVES:
            for i in range(1201):
                t = i / 1200
                w = ((1 - t) ** 3, 3 * t * (1 - t) ** 2, 3 * t * t * (1 - t), t ** 3)
                x, y = (at(sum(q * p[j] for q, p in zip(w, (a, b, c, e)))) for j in (0, 1))
                d.ellipse([x - 2 * k, y - 2 * k, x + 2 * k, y + 2 * k], fill=BLUE)
        for box, color in BOXES:
            d.rounded_rectangle([at(v) for v in box], radius=4 * k, fill=color)
    if corner:
        mask = Image.new("L", (n, n), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, n - 1, n - 1], radius=corner * n, fill=255)
        im.putalpha(mask)
    return im.resize((px, px), Image.LANCZOS)


def save(im, *path):
    target = os.path.join(*path)
    im.save(target + ".tmp", format="PNG", optimize=True)
    os.replace(target + ".tmp", target)
    print(os.path.relpath(target, ROOT), im.size[0])


if __name__ == "__main__":
    icon = draw(1024, corner=0.22)
    save(icon, ROOT, "icon.png")
    save(icon.resize((512, 512), Image.LANCZOS), ROOT, "guide", "pages", "assets", "icon.png")
    if os.path.exists(os.path.join(RES, "drawable-nodpi", "brand_logo.png")):
        save(draw(192, corner=0.22), RES, "drawable-nodpi", "brand_logo.png")
    for folder, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        save(draw(px, corner=0.22), RES, "mipmap-" + folder, "ic_launcher.png")
        save(draw(px, corner=0.5), RES, "mipmap-" + folder, "ic_launcher_round.png")
    save(draw(432, full=True, background=False), RES, "mipmap-xxxhdpi", "ic_launcher_foreground.png")
    save(draw(432, full=True, nodes=False), RES, "mipmap-xxxhdpi", "ic_launcher_background.png")
