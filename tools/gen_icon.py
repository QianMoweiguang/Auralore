# -*- coding: utf-8 -*-
"""
把用户提供的新图标（512×512 RGBA，圆角方形、AURA LORE 字样、深蓝底）转成 Android 图标资源。

与旧版脚本的区别：
  * 旧图只有一种字形色（青色），按「单色投影」求 alpha 即可；
    新图有三种字形色（白 / 淡紫 / 亮蓝），改为按调色板逐像素挑最吻合的那一种求 alpha，
    这样前景合成回同色底上与原图逐像素一致。
  * 旧图底色带渐变，新图底色是纯色，所以背景层用纯色，避免字形边缘出现色边。
  * 前景把内容包围盒的「对角线」压进 66dp 安全圆，圆形遮罩也不会切到字。

产出：
  res/drawable/ic_launcher_background.xml              自适应图标背景层（纯色）
  res/mipmap-anydpi-v26/ic_launcher.xml                自适应图标
  res/mipmap-anydpi-v26/ic_launcher_round.xml          圆形自适应图标
  res/mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher.png            旧式方形图标（满幅，无透明角）
  res/mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher_round.png      旧式圆形图标
  res/mipmap-{m,h,xh,xxh,xxxh}dpi/ic_launcher_foreground.png 自适应图标前景层

用法：python tools/gen_icon.py <源图> <res 目录> [预览图输出路径]
"""
import os
import sys
from collections import Counter

from PIL import Image, ImageDraw

SRC = sys.argv[1]
RES = sys.argv[2]
PREVIEW = sys.argv[3] if len(sys.argv) > 3 else None

im = Image.open(SRC).convert("RGBA")
W, H = im.size
px = im.load()
print("source size", W, H)

# ---------- 背景色：不透明像素的中位数（底色占绝大多数，中位数一定落在底色上） ----------
opaque = [px[x, y][:3] for y in range(H) for x in range(W) if px[x, y][3] == 255]
opaque.sort()
BG = tuple(opaque[len(opaque) // 2][i] for i in range(3))
print("BG", BG, "#%02X%02X%02X" % BG)


def dist(color):
    """与底色在三个通道上的最大差值"""
    return max(abs(color[i] - BG[i]) for i in range(3))


# ---------- 字形调色板：离底色足够远的高频纯色，彼此相差明显的最多取 4 种 ----------
counts = Counter(opaque)
palette = []
for color, _ in counts.most_common():
    if dist(color) < 60:
        continue
    if all(max(abs(color[i] - p[i]) for i in range(3)) > 12 for p in palette):
        palette.append(color)
    if len(palette) == 4:
        break
print("palette", palette)


# ---------- 抠前景：每个像素按「底色 → 某种字形色」的混合比例求 alpha ----------
def build_foreground():
    out = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    op = out.load()
    vectors = []
    for color in palette:
        cb = (color[0] - BG[0], color[1] - BG[1], color[2] - BG[2])
        vectors.append((color, cb, cb[0] * cb[0] + cb[1] * cb[1] + cb[2] * cb[2]))
    for y in range(H):
        for x in range(W):
            r, g, b, a0 = px[x, y]
            if a0 < 255:
                continue  # 圆角以外是透明的，直接丢掉
            d = (r - BG[0], g - BG[1], b - BG[2])
            best = None
            for color, cb, denom in vectors:
                a = (d[0] * cb[0] + d[1] * cb[1] + d[2] * cb[2]) / denom
                a = 0.0 if a < 0.0 else (1.0 if a > 1.0 else a)
                resid = 0.0
                for i in range(3):
                    e = d[i] - a * cb[i]
                    resid += e * e
                if best is None or resid < best[0]:
                    best = (resid, a, color)
            a = best[1]
            if a < 0.04:
                continue  # 底色自身（含圆角边缘那圈极轻微的抗锯齿）
            color = best[2]
            op[x, y] = (color[0], color[1], color[2], int(round(a * 255)))
    return out


fg = build_foreground()
bbox = fg.getchannel("A").point(lambda v: 255 if v > 30 else 0).getbbox()
cw = bbox[2] - bbox[0]
ch = bbox[3] - bbox[1]
print("foreground bbox", bbox, "content", cw, ch)

# ---------- 旧式图标：把原图贴到铺满底色的方形画布上，圆角外不留透明 ----------
full = Image.new("RGB", (W, H), BG)
full.paste(im.convert("RGB"), (0, 0), im.getchannel("A"))

circle = Image.new("RGB", (W, H), BG)
circle_mask = Image.new("L", (W, H), 0)
ImageDraw.Draw(circle_mask).ellipse((0, 0, W - 1, H - 1), fill=255)
circle.paste(full, (0, 0), circle_mask)

DENSITIES = [("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)]
ADAPTIVE = [("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)]

# 自适应前景：内容包围盒的对角线压进安全区（66dp / 108dp ≈ 0.611），留一点余量取 0.62
SAFE = 0.62
DIAG = (cw * cw + ch * ch) ** 0.5
print("content diagonal", round(DIAG, 1), "scale to fit safe circle")


def write_png(img, path, size):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.resize((size, size), Image.LANCZOS).save(path, optimize=True)
    print("wrote", path, size)


for name, size in DENSITIES:
    write_png(full, os.path.join(RES, "mipmap-" + name, "ic_launcher.png"), size)
    write_png(circle, os.path.join(RES, "mipmap-" + name, "ic_launcher_round.png"), size)

crop = fg.crop(bbox)
for name, size in ADAPTIVE:
    scale = (size * SAFE) / DIAG
    nw = max(1, int(round(cw * scale)))
    nh = max(1, int(round(ch * scale)))
    # 先转预乘 alpha 再缩放，否则半透明边缘会混入透明像素的黑色
    piece = crop.convert("RGBa").resize((nw, nh), Image.LANCZOS).convert("RGBA")
    canvas = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    canvas.alpha_composite(piece, ((size - nw) // 2, (size - nh) // 2))
    path = os.path.join(RES, "mipmap-" + name, "ic_launcher_foreground.png")
    os.makedirs(os.path.dirname(path), exist_ok=True)
    canvas.save(path, optimize=True)
    print("wrote", path, size, "content", nw, nh)

# ---------- 背景层：纯色 ----------
os.makedirs(os.path.join(RES, "drawable"), exist_ok=True)
with open(os.path.join(RES, "drawable", "ic_launcher_background.xml"), "w", encoding="utf-8") as f:
    f.write(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<shape xmlns:android="http://schemas.android.com/apk/res/android"\n'
        '    android:shape="rectangle">\n'
        '  <solid android:color="#%02X%02X%02X" />\n'
        '</shape>\n' % BG
    )
print("wrote ic_launcher_background.xml")

os.makedirs(os.path.join(RES, "mipmap-anydpi-v26"), exist_ok=True)
for name in ("ic_launcher", "ic_launcher_round"):
    with open(os.path.join(RES, "mipmap-anydpi-v26", name + ".xml"), "w", encoding="utf-8") as f:
        f.write(
            '<?xml version="1.0" encoding="utf-8"?>\n'
            '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
            '  <background android:drawable="@drawable/ic_launcher_background" />\n'
            '  <foreground android:drawable="@mipmap/ic_launcher_foreground" />\n'
            '  <monochrome android:drawable="@mipmap/ic_launcher_foreground" />\n'
            '</adaptive-icon>\n'
        )
    print("wrote", name + ".xml (anydpi-v26)")

# ---------- 预览图：模拟桌面启动器的圆角方形与圆形遮罩，供人工核对 ----------
if PREVIEW:
    size = 432
    layer = Image.new("RGBA", (size, size), BG + (255,))
    layer.alpha_composite(Image.open(os.path.join(RES, "mipmap-xxxhdpi", "ic_launcher_foreground.png")).convert("RGBA"))
    # 桌面实际可见范围是画布中间的 72/108
    inner = int(size * 72 / 108)
    offset = (size - inner) // 2

    def masked(radius):
        mask = Image.new("L", (size, size), 0)
        ImageDraw.Draw(mask).rounded_rectangle(
            (offset, offset, offset + inner - 1, offset + inner - 1), radius=radius, fill=255
        )
        return mask

    preview = Image.new("RGB", (size * 3 + 40, size), (60, 60, 60))
    preview.paste(layer.convert("RGB"), (0, 0), masked(int(inner * 0.28)))
    preview.paste(layer.convert("RGB"), (size + 20, 0), masked(inner // 2))
    preview.paste(full.resize((size, size), Image.LANCZOS), (size * 2 + 40, 0))
    preview.save(PREVIEW)
    print("wrote preview", PREVIEW)
