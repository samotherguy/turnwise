"""Turnwise app icon: two voices as two dashed waveforms (green, amber) that are
also, subtly, two cats facing each other, on near-black.

    python3 docs/brand/make-icon.py

writes docs/brand/icon.svg, and with rsvg-convert installed (brew install librsvg)
also the iPhone icon and the Android launcher foreground."""
import math, sys
BG, G, Y = "#0E1110", "#22C55E", "#F5B83D"
D, P, W = 30, 46, 56          # dash height, step, full width
UP = 0
SHIFT = 36
X = lambda v: round(512 + (v - 512) * 1.14) + SHIFT
KEY = f' stroke="{BG}" stroke-width="12" paint-order="stroke"'

def dash(x, y, f, c, key=False):
    w, h = W * (0.45 + 0.55 * f), D * (0.55 + 0.45 * f)
    return f'<rect x="{x-w/2:.1f}" y="{y-h/2:.1f}" width="{w:.1f}" height="{h:.1f}" rx="{h/2:.1f}" fill="{c}"{KEY if key else ""}/>'

def eye(x, y, c):
    # traced from Antigravity's eye 2: a leaf with a raised back corner and a round belly,
    # a narrow dark pupil near the front, and a small triangle pointing across
    d = 1 if c == G else -1
    return (f'<g transform="translate({x} {y}) scale({d * 1.0:.2f} 1.0)">'
            f'<path d="M-36,-20 C-22,-11 2,-11 20,-11 L37,2 L20,15 C6,30 -28,26 -36,-20 Z" fill="{c}" stroke="{c}" stroke-width="2" stroke-linejoin="round"/>'
            f'<ellipse cx="16.5" cy="2" rx="4.8" ry="15" fill="{BG}"/></g>')

def ear(x, y, c):
    r = W / 2; lean = 16 if c == G else -16
    return f'<path d="M{x-r} {y+6} A{r} {r} 0 0 0 {x+r} {y+6} L{x+lean} {y-r-30} Z" fill="{c}" stroke="{c}" stroke-width="6" stroke-linejoin="round"/>'

def column(x, t, b, c, kind=None, key=False):
    n = max(1, int((b - t - D) // P) + 1)
    top = t + ((b - t - D) - (n - 1) * P) / 2 + D / 2
    ys = [top + i * P for i in range(n)]; mid = (n - 1) / 2; s = ""
    eyei = min(range(n), key=lambda i: abs(ys[i] - ((400 if c == G else 456) - UP))) if kind == "eye" else None
    for i, y in enumerate(ys):
        f = 1 - abs(i - mid) / (mid + 1)
        if kind == "ear" and i == 0: s += ear(x, y, c)
        elif i == eyei: s += eye(x, y, c)
        else: s += dash(x, y, f, c, key)
    return s, ys[-1]

def bez(p0, p1, p2, p3, t):
    u = 1 - t
    return (u**3*p0[0] + 3*u*u*t*p1[0] + 3*u*t*t*p2[0] + t**3*p3[0],
            u**3*p0[1] + 3*u*u*t*p1[1] + 3*u*t*t*p2[1] + t**3*p3[1])

def tail(segs, c):
    pts = []
    for sg in segs: pts += [bez(*sg, i / 300) for i in range(300)]
    pts.append(segs[-1][3]); acc = [0]
    for a, b in zip(pts, pts[1:]): acc.append(acc[-1] + math.hypot(b[0]-a[0], b[1]-a[1]))
    n = int(acc[-1] // P) + 1; o = ""
    for k in range(n):
        i = min(range(len(acc)), key=lambda j: abs(acc[j] - k * P))
        a, b = pts[max(i-1, 0)], pts[min(i+1, len(pts)-1)]
        dx, dy = b[0]-a[0], b[1]-a[1]; L = math.hypot(dx, dy) or 1; nx, ny = -dy/L, dx/L
        f = (1 - k / (n - 1)) ** 0.8 if n > 1 else 1
        w, h = 20 + (W - 20) * f, 12 + (D - 12) * f; half = (w - h) / 2; px, py = pts[i]
        o += f'<line x1="{px-nx*half:.1f}" y1="{py-ny*half:.1f}" x2="{px+nx*half:.1f}" y2="{py+ny*half:.1f}" stroke="{c}" stroke-width="{h:.1f}" stroke-linecap="round"/>'
    return o

GREEN = [(112, 372, 580, None), (204, 196, 760, "ear"), (296, 250, 690, None), (388, 310, 630, "eye")]
AMBER = [(572, 374, 694, "eye"), (664, 314, 754, None), (756, 252, 824, "ear"), (848, 424, 644, None)]

def body():
    out = ""
    for x, t, b, k in GREEN:
        x = X(x + 18); s, last = column(x, t - UP, b - UP, G, k); out += s
    out += column(X(498), 370 - UP, 600 - UP, G)[0]
    out += column(X(462), 400 - UP, 640 - UP, Y, key=True)[0]
    for j, (x, t, b, k) in enumerate(AMBER):
        x = X(x - 18); s, last = column(x, t - UP, b - UP, Y, k, key=(j == 0)); out += s
    return out

def svg(size=1024, rounded=True):
    r = 230 if rounded else 0
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="{size}" height="{size}" viewBox="0 0 1024 1024">'
            f'<rect width="1024" height="1024" rx="{r}" fill="{BG}"/>{body()}</svg>')

def android_foreground():
    # Android masks the icon to a circle or squircle: keep the mark inside the middle 60%.
    k = 0.6; o = 512 * (1 - k)
    return (f'<svg xmlns="http://www.w3.org/2000/svg" width="1024" height="1024" viewBox="0 0 1024 1024">'
            f'<g transform="translate({o} {o}) scale({k})">{body()}</g></svg>')

if __name__ == "__main__":
    import os, subprocess, shutil
    here = os.path.dirname(os.path.abspath(__file__)); repo = os.path.dirname(os.path.dirname(here))
    open(os.path.join(here, "icon.svg"), "w").write(svg())
    if shutil.which("rsvg-convert"):
        square = os.path.join(here, "icon-square.svg"); open(square, "w").write(svg(rounded=False))
        fg = os.path.join(here, "icon-android-fg.svg"); open(fg, "w").write(android_foreground())
        def render(src, size, out): subprocess.run(["rsvg-convert", "-w", str(size), "-h", str(size), src, "-o", out], check=True)
        render(square, 1024, os.path.join(repo, "ios/Turnwise/Assets.xcassets/AppIcon.appiconset/icon-1024.png"))
        # The Mac wants a rounded square with a margin around it, in every size.
        mac = os.path.join(here, "icon-mac.svg"); open(mac, "w").write(svg().replace('viewBox="0 0 1024 1024"', 'viewBox="-124 -124 1272 1272"'))
        for px in (16, 32, 64, 128, 256, 512, 1024): render(mac, px, os.path.join(repo, f"ios/Mac/Assets.xcassets/AppIcon.appiconset/{px}.png"))
        os.remove(mac)
        res = os.path.join(repo, "android/app/src/main/res")
        for dpi, px in (("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)):
            render(fg, px, os.path.join(res, f"drawable-{dpi}", "ic_launcher_fg.png"))
        os.remove(square); os.remove(fg)
