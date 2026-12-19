"""Original box art and gameplay pictures for the made-up games used in the store screenshots.

python3 tools/make_demo_art.py app/src/main/res/font/outfit.ttf app/src/test/resources/demo
"""
import math, random, sys, os
import cairocffi as cairo
from PIL import Image, ImageDraw, ImageFont

FONT, OUT = sys.argv[1], sys.argv[2]
os.makedirs(OUT, exist_ok=True)

GAMES = [  # id, title, palette (top, bottom, accent), scene
    ("neon-drift", "NEON\nDRIFT", ("#1b0b3a", "#ff2e88", "#ffd23f"), "road"),
    ("thunder-ridge", "THUNDER\nRIDGE", ("#0b1e3a", "#2c7be5", "#f6f740"), "peaks"),
    ("castle-of-echoes", "CASTLE OF\nECHOES", ("#120a24", "#6b2fbf", "#ffb347"), "castle"),
    ("star-courier", "STAR\nCOURIER", ("#02030c", "#1f3b8f", "#7cf3ff"), "space"),
    ("midnight-circuit", "MIDNIGHT\nCIRCUIT", ("#04040e", "#3a0ca3", "#4cc9f0"), "road"),
    ("sky-lancer", "SKY\nLANCER", ("#0a3d62", "#78e08f", "#fad390"), "sky"),
    ("gem-cavern", "GEM\nCAVERN", ("#0d0221", "#0f7173", "#f05d23"), "gems"),
    ("pocket-golem", "POCKET\nGOLEM", ("#183a1d", "#8bac0f", "#e8fccf"), "peaks"),
    ("turbo-tide", "TURBO\nTIDE", ("#023e8a", "#00b4d8", "#ffd60a"), "sea"),
    ("jet-pack-pete", "JET PACK\nPETE", ("#000000", "#d00000", "#ffffff"), "space"),
    ("lantern-fox", "LANTERN\nFOX", ("#231942", "#e76f51", "#f4d35e"), "castle"),
    ("pixel-knights", "PIXEL\nKNIGHTS", ("#1d3557", "#457b9d", "#f1faee"), "castle"),
    ("coral-blaster", "CORAL\nBLASTER", ("#03045e", "#ff006e", "#8ecae6"), "sea"),
    ("rocket-mole", "ROCKET\nMOLE", ("#3d0c02", "#f48c06", "#ffe8d6"), "gems"),
]

def hexc(h, a=1.0):
    h = h.lstrip("#"); return (int(h[0:2], 16) / 255, int(h[2:4], 16) / 255, int(h[4:6], 16) / 255, a)

def scene(ctx, w, h, kind, pal, rnd):
    top, bot, acc = pal
    g = cairo.LinearGradient(0, 0, 0, h); g.add_color_stop_rgba(0, *hexc(top)); g.add_color_stop_rgba(1, *hexc(bot))
    ctx.set_source(g); ctx.paint()
    hz = h * 0.62
    if kind in ("space",):
        for _ in range(260):
            ctx.set_source_rgba(1, 1, 1, rnd.uniform(0.2, 1)); ctx.arc(rnd.uniform(0, w), rnd.uniform(0, h), rnd.uniform(0.6, 2.4), 0, 6.3); ctx.fill()
        rg = cairo.RadialGradient(w * 0.68, h * 0.42, 10, w * 0.68, h * 0.42, w * 0.34)
        rg.add_color_stop_rgba(0, *hexc(acc)); rg.add_color_stop_rgba(1, *hexc(bot))
        ctx.set_source(rg); ctx.arc(w * 0.68, h * 0.42, w * 0.3, 0, 6.3); ctx.fill()
        ctx.set_source_rgba(*hexc(acc, 0.7)); ctx.set_line_width(w * 0.012); ctx.save(); ctx.translate(w * 0.68, h * 0.42); ctx.scale(1, 0.25)
        ctx.arc(0, 0, w * 0.46, 0, 6.3); ctx.restore(); ctx.stroke()
        return
    # sun with stripes
    sx, sy, sr = w * 0.5, hz - h * 0.02, w * 0.3
    sg = cairo.LinearGradient(0, sy - sr, 0, sy); sg.add_color_stop_rgba(0, *hexc(acc)); sg.add_color_stop_rgba(1, *hexc(bot))
    ctx.save(); ctx.rectangle(0, 0, w, hz); ctx.clip()
    ctx.set_source(sg); ctx.arc(sx, sy, sr, 0, 6.3); ctx.fill()
    ctx.set_source_rgba(*hexc(top))
    for i in range(6):
        y = sy - sr * 0.55 + i * sr * 0.11; ctx.rectangle(0, y, w, sr * 0.012 * (i + 2)); ctx.fill()
    ctx.restore()
    if kind in ("peaks", "castle"):
        ctx.set_source_rgba(*hexc(top, 0.95)); ctx.move_to(0, hz)
        x = 0
        while x < w:
            x += rnd.uniform(w * 0.06, w * 0.16); ctx.line_to(x, hz - rnd.uniform(h * 0.05, h * 0.25))
        ctx.line_to(w, hz); ctx.close_path(); ctx.fill()
    if kind == "castle":
        ctx.set_source_rgba(*hexc(top))
        cx = w * 0.5
        for dx, tw, th in ((-0.2, 0.08, 0.3), (0.2, 0.08, 0.3), (0, 0.12, 0.42), (-0.1, 0.06, 0.22), (0.1, 0.06, 0.22)):
            ctx.rectangle(cx + dx * w - tw * w / 2, hz - th * h, tw * w, th * h); ctx.fill()
            ctx.move_to(cx + dx * w - tw * w * 0.7, hz - th * h); ctx.line_to(cx + dx * w, hz - th * h - tw * h * 0.9); ctx.line_to(cx + dx * w + tw * w * 0.7, hz - th * h); ctx.fill()
        ctx.set_source_rgba(*hexc(acc, 0.9))
        for _ in range(9): ctx.rectangle(cx + rnd.uniform(-0.2, 0.2) * w, hz - rnd.uniform(0.08, 0.3) * h, w * 0.012, h * 0.02); ctx.fill()
    if kind == "sky":
        ctx.set_source_rgba(1, 1, 1, 0.85)
        for _ in range(7):
            cx, cy, r = rnd.uniform(0, w), rnd.uniform(h * 0.1, h * 0.5), rnd.uniform(w * 0.04, w * 0.09)
            for k in range(4): ctx.arc(cx + k * r * 0.8, cy + (k % 2) * r * 0.2, r, 0, 6.3); ctx.fill()
    # floor
    if kind in ("sea",):
        for i in range(14):
            y = hz + (h - hz) * (i / 14) ** 1.6
            ctx.set_source_rgba(*hexc(acc, 0.15 + i * 0.04)); ctx.rectangle(0, y, w, (h - hz) * 0.03 + i); ctx.fill()
    else:
        fg = cairo.LinearGradient(0, hz, 0, h); fg.add_color_stop_rgba(0, *hexc(top)); fg.add_color_stop_rgba(1, 0, 0, 0, 1)
        ctx.set_source(fg); ctx.rectangle(0, hz, w, h - hz); ctx.fill()
        ctx.set_source_rgba(*hexc(acc, 0.55)); ctx.set_line_width(max(1, w * 0.004))
        for i in range(1, 16):
            y = hz + (h - hz) * (i / 15) ** 2; ctx.move_to(0, y); ctx.line_to(w, y); ctx.stroke()
        for i in range(-12, 13):
            ctx.move_to(w / 2 + i * w * 0.02, hz); ctx.line_to(w / 2 + i * w * 0.22, h); ctx.stroke()
    if kind == "road":
        ctx.set_source_rgba(0, 0, 0, 0.75); ctx.move_to(w * 0.47, hz); ctx.line_to(w * 0.53, hz); ctx.line_to(w * 0.85, h); ctx.line_to(w * 0.15, h); ctx.fill()
        ctx.set_source_rgba(*hexc(acc))
        for i in range(8):
            t0, t1 = (i / 8) ** 2, ((i + 0.5) / 8) ** 2
            y0, y1 = hz + (h - hz) * t0, hz + (h - hz) * t1
            ctx.move_to(w / 2 - 1 - t0 * w * 0.01, y0); ctx.line_to(w / 2 + 1 + t0 * w * 0.01, y0); ctx.line_to(w / 2 + 1 + t1 * w * 0.01, y1); ctx.line_to(w / 2 - 1 - t1 * w * 0.01, y1); ctx.fill()
    if kind == "gems":
        for _ in range(10):
            cx, cy, r = rnd.uniform(w * 0.1, w * 0.9), rnd.uniform(hz, h * 0.95), rnd.uniform(w * 0.03, w * 0.07)
            c = rnd.choice([acc, "#7cf3ff", "#ff5fd2", "#9b5de5"])
            ctx.set_source_rgba(*hexc(c)); ctx.move_to(cx, cy - r); ctx.line_to(cx + r * 0.8, cy - r * 0.2); ctx.line_to(cx, cy + r); ctx.line_to(cx - r * 0.8, cy - r * 0.2); ctx.fill()
            ctx.set_source_rgba(1, 1, 1, 0.5); ctx.move_to(cx, cy - r); ctx.line_to(cx + r * 0.3, cy - r * 0.2); ctx.line_to(cx - r * 0.3, cy - r * 0.2); ctx.fill()

def box(gid, title, pal, kind, i):
    w, h = 600, 800
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, w, h); ctx = cairo.Context(s)
    scene(ctx, w, h, kind, pal, random.Random(i * 31 + 7))
    vg = cairo.LinearGradient(0, 0, 0, h * 0.4); vg.add_color_stop_rgba(0, 0, 0, 0, 0.55); vg.add_color_stop_rgba(1, 0, 0, 0, 0)
    ctx.set_source(vg); ctx.paint()
    s.write_to_png("/tmp/_box.png")
    im = Image.open("/tmp/_box.png").convert("RGB"); d = ImageDraw.Draw(im)
    lines = title.split("\n"); size = 108 if max(len(l) for l in lines) <= 7 else 84
    f = ImageFont.truetype(FONT, size); f.set_variation_by_axes([900])
    y = 56
    for l in lines:
        tw = d.textlength(l, font=f)
        for o in range(7, 0, -1): d.text(((w - tw) / 2 + o, y + o), l, font=f, fill=(0, 0, 0))
        d.text(((w - tw) / 2, y), l, font=f, fill=tuple(int(pal[2].lstrip("#")[k:k + 2], 16) for k in (0, 2, 4)))
        y += int(size * 1.0)
    small = ImageFont.truetype(FONT, 26); small.set_variation_by_axes([700])
    d.rectangle((0, h - 54, w, h), fill=(8, 8, 14))
    d.text((24, h - 44), "TORUS ARCADE", font=small, fill=(230, 230, 240))
    d.text((w - 24 - d.textlength("1 PLAYER", font=small), h - 44), "1 PLAYER", font=small, fill=(160, 160, 180))
    im.save(f"{OUT}/box_{gid}.png")

def snap(gid, pal, kind, i):
    w, h = 320, 224
    s = cairo.ImageSurface(cairo.FORMAT_ARGB32, w, h); ctx = cairo.Context(s); ctx.set_antialias(cairo.ANTIALIAS_NONE)
    scene(ctx, w, h, kind, pal, random.Random(i * 17 + 3))
    s.write_to_png("/tmp/_snap.png")
    im = Image.open("/tmp/_snap.png").convert("RGB").quantize(32).convert("RGB")
    d = ImageDraw.Draw(im); rnd = random.Random(i)
    # a hero sprite and a few platforms
    acc = tuple(int(pal[2].lstrip("#")[k:k + 2], 16) for k in (0, 2, 4))
    px, py = 70 + rnd.randint(0, 60), 150
    for (x, y, c) in [(1, 0, acc), (2, 0, acc), (0, 1, (255, 255, 255)), (1, 1, acc), (2, 1, acc), (3, 1, (255, 255, 255)), (1, 2, acc), (2, 2, acc), (0, 3, acc), (3, 3, acc)]:
        d.rectangle((px + x * 5, py + y * 5, px + x * 5 + 4, py + y * 5 + 4), fill=c)
    for k in range(3):
        bx = 150 + k * 50 + rnd.randint(-10, 10); by = 120 - k * 18
        d.rectangle((bx, by, bx + 40, by + 6), fill=(20, 20, 30)); d.rectangle((bx, by, bx + 40, by + 2), fill=acc)
    f = ImageFont.load_default()
    d.text((8, 6), "1UP  %06d" % (rnd.randint(10, 999) * 100), font=f, fill=(255, 255, 255))
    d.text((w - 72, 6), "TIME %03d" % rnd.randint(100, 400), font=f, fill=(255, 255, 255))
    im.save(f"{OUT}/snap_{gid}.png")

for i, (gid, title, pal, kind) in enumerate(GAMES):
    box(gid, title, pal, kind, i); snap(gid, pal, kind, i)
print("done", len(GAMES))
