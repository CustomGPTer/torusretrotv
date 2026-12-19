#!/usr/bin/env python3
"""Draws Torus Retro TV's launcher icon and TV banner (original artwork: a glowing torus ring).

Usage: make_icons.py <app/src/main/res> <outfit.ttf>
"""
import math, os, sys
import cairocffi as cairo
from PIL import Image, ImageDraw, ImageFont, ImageFilter

A = (0x6E / 255, 0x8B / 255, 1.0)
B = (1.0, 0x5F / 255, 0xD2 / 255)
C = (0x39 / 255, 0xE6 / 255, 1.0)

def lerp(a, b, t): return tuple(a[i] + (b[i] - a[i]) * t for i in range(3))

def torus(ctx, cx, cy, big, tube, tilt=1.12, spin=0.6, rings=34, segs=28, lines=14, lsegs=90, width=1.0):
    st, ct = math.sin(tilt), math.cos(tilt)
    def proj(th, ph):
        rr = big + tube * math.cos(ph)
        x = rr * math.cos(th + spin); y = rr * math.sin(th + spin); z = tube * math.sin(ph)
        y2 = y * ct + z * st; z2 = -y * st + z * ct
        return cx + x, cy + y2, z2
    ctx.set_operator(cairo.OPERATOR_SCREEN)
    ctx.set_line_cap(cairo.LINE_CAP_BUTT)
    for i in range(rings):
        th = i / rings * 2 * math.pi
        prev = proj(th, 0)
        col = lerp(A, B, (math.sin(th + spin) + 1) / 2)
        for j in range(1, segs + 1):
            cur = proj(th, j / segs * 2 * math.pi)
            front = max(0, min(1, 1 - ((prev[2] + cur[2]) / 2 / big + 1) / 2))
            ctx.set_source_rgba(*col, 0.10 + 0.55 * front)
            ctx.set_line_width(width * (0.9 + front * 1.6))
            ctx.move_to(prev[0], prev[1]); ctx.line_to(cur[0], cur[1]); ctx.stroke()
            prev = cur
    for k in range(lines):
        ph = k / lines * 2 * math.pi
        prev = proj(0, ph)
        for j in range(1, lsegs + 1):
            cur = proj(j / lsegs * 2 * math.pi, ph)
            front = max(0, min(1, 1 - ((prev[2] + cur[2]) / 2 / big + 1) / 2))
            ctx.set_source_rgba(*lerp(C, A, front), 0.08 + 0.72 * front)
            ctx.set_line_width(width * (0.8 + front * 2.0))
            ctx.move_to(prev[0], prev[1]); ctx.line_to(cur[0], cur[1]); ctx.stroke()
            prev = cur
    ctx.set_operator(cairo.OPERATOR_OVER)

def background(ctx, w, h):
    g = cairo.LinearGradient(0, 0, w, h)
    g.add_color_stop_rgb(0, 0.05, 0.06, 0.14); g.add_color_stop_rgb(1, 0.01, 0.01, 0.04)
    ctx.set_source(g); ctx.paint()

def glow(ctx, cx, cy, r, col, a):
    g = cairo.RadialGradient(cx, cy, 0, cx, cy, r)
    g.add_color_stop_rgba(0, *col, a); g.add_color_stop_rgba(1, *col, 0)
    ctx.set_source(g); ctx.arc(cx, cy, r, 0, 2 * math.pi); ctx.fill()

def surface_to_pil(s):
    s.flush()
    img = Image.frombuffer("RGBA", (s.get_width(), s.get_height()), bytes(s.get_data()), "raw", "BGRA", 0, 1)
    return img.copy()

def font(path, size, weight=900):
    f = ImageFont.truetype(path, size)
    try: f.set_variation_by_axes([weight])
    except Exception: pass
    return f

def icon(size, path_font, full=True):
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, size, size); ctx = cairo.Context(s)
    if full: background(ctx, size, size)
    c = size / 2
    glow(ctx, c, c, size * 0.48, A, 0.35)
    glow(ctx, c * 0.8, c * 1.2, size * 0.35, B, 0.18)
    torus(ctx, c, c * 0.98, size * 0.27, size * 0.105, width=max(1.0, size / 180))
    glow(ctx, c * 0.86, c * 1.16, size * 0.07, (1, 1, 1), 0.6)
    return surface_to_pil(s)

def banner(w, h, path_font):
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, w, h); ctx = cairo.Context(s)
    background(ctx, w, h)
    glow(ctx, w * 0.2, h * 0.5, h * 0.9, A, 0.38)
    glow(ctx, w * 0.9, h * 0.1, h * 0.8, B, 0.16)
    torus(ctx, w * 0.21, h * 0.5, h * 0.24, h * 0.085, width=max(1.0, w / 320))
    img = surface_to_pil(s)
    d = ImageDraw.Draw(img)
    f1 = font(path_font, int(h * 0.2), 900)
    f2 = font(path_font, int(h * 0.155), 900)
    f3 = font(path_font, int(h * 0.075), 600)
    x = int(w * 0.39)
    d.text((x, int(h * 0.22)), "TORUS", font=f1, fill=(244, 246, 255, 255))
    d.text((x, int(h * 0.44)), "RETRO", font=f1, fill=(244, 246, 255, 255))
    # the TV pill
    tw = d.textlength("TV", font=f2)
    px, py = x + d.textlength("RETRO", font=f1) + h * 0.05, int(h * 0.47)
    pill = Image.new("RGBA", img.size, (0, 0, 0, 0)); pd = ImageDraw.Draw(pill)
    pd.rounded_rectangle([px, py, px + tw + h * 0.09, py + h * 0.2], radius=int(h * 0.06), fill=(0x9C, 0x75, 0xF0, 255))
    img = Image.alpha_composite(img, pill); d = ImageDraw.Draw(img)
    d.text((px + h * 0.045, py - h * 0.012), "TV", font=f2, fill=(255, 255, 255, 255))
    d.text((x, int(h * 0.73)), "EVERY CLASSIC · ONE SCREEN", font=f3, fill=(169, 178, 212, 255))
    return img

if __name__ == "__main__":
    res, ttf = sys.argv[1], sys.argv[2]
    for name, px in {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}.items():
        d = os.path.join(res, f"mipmap-{name}"); os.makedirs(d, exist_ok=True)
        big = icon(px * 4, ttf).resize((px, px), Image.LANCZOS)
        mask = Image.new("L", (px, px), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, px - 1, px - 1], radius=int(px * 0.22), fill=255)
        big.putalpha(mask); big.save(os.path.join(d, "ic_launcher.png"))
        fg = icon(int(px * 2.25) * 2, ttf, full=False).resize((int(px * 2.25), int(px * 2.25)), Image.LANCZOS)
        fg.save(os.path.join(d, "ic_launcher_foreground.png"))
    for name, (w, h) in {"drawable-xhdpi": (320, 180), "drawable-xxxhdpi": (640, 360)}.items():
        d = os.path.join(res, name); os.makedirs(d, exist_ok=True)
        banner(w * 2, h * 2, ttf).resize((w, h), Image.LANCZOS).convert("RGB").save(os.path.join(d, "banner.png"), optimize=False)
    banner(1280, 720, ttf).convert("RGB").save(os.path.join(res, "..", "..", "..", "..", "store-banner.png"))
    icon(1024, ttf).save(os.path.join(res, "..", "..", "..", "..", "store-icon.png"))
    print("icons done")
