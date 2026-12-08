"""سكّتي 3D glossy lettering (user ref: inflated glossy Egyptian folk poster lettering, gold rim, extrusion),
sitting on a short asphalt road with a dashed centre line. art(N, color) -> RGBA. Preview sheet when run."""
from PIL import Image, ImageDraw, ImageFont, ImageFilter, ImageChops
import numpy as np, os
R = os.path.dirname(os.path.abspath(__file__))
F = os.path.join(R, 'fonts/Lalezar.ttf')

def text_mask(N, k):
    m = Image.new('L', (N, N), 0); d = ImageDraw.Draw(m); t = 'سكّتي'
    ft = ImageFont.truetype(F, int(k * 0.5)); b = d.textbbox((0, 0), t, font=ft, direction='rtl', language='ar')
    if b[2] - b[0] > k * 0.84: ft = ImageFont.truetype(F, int(k * 0.5 * k * 0.84 / (b[2] - b[0]))); b = d.textbbox((0, 0), t, font=ft, direction='rtl', language='ar')
    x = N / 2 - (b[2] - b[0]) / 2 - b[0]; y = N * 0.42 - (b[3] - b[1]) / 2 - b[1]
    d.text((x, y), t, font=ft, fill=255, direction='rtl', language='ar'); return m, (b[3] - b[1]) / 2 + N * 0.42

def solid(mask, col):
    im = Image.new('RGBA', mask.size, col + (255,)); im.putalpha(mask); return im

def dk(c, f): return tuple(max(0, min(255, int(v * f))) for v in c)

def art(N, col, road=True, bg=None):
    k = N; im = Image.new('RGBA', (N, N), bg + (255,) if bg else (0, 0, 0, 0))
    m, base = text_mask(N, k)
    rim = m.filter(ImageFilter.MaxFilter(int(k * 0.022) | 1))
    if road:   # short asphalt road under the word, with yellow dashes and speed streaks
        rd = Image.new('RGBA', (N, N), (0, 0, 0, 0)); d = ImageDraw.Draw(rd); y0 = base + k * 0.02; h = k * 0.12
        d.polygon([(k * 0.04, y0 + h), (k * 0.96, y0 + h), (k * 0.86, y0), (k * 0.14, y0)], fill=(52, 56, 64, 255))
        d.line([(k * 0.15, y0 + h * .02), (k * 0.85, y0 + h * .02)], fill=(235, 235, 235, 255), width=max(1, int(k * .008)))
        d.line([(k * 0.05, y0 + h * .97), (k * 0.95, y0 + h * .97)], fill=(235, 235, 235, 255), width=max(1, int(k * .008)))
        for i in range(5):
            x = k * (0.16 + i * 0.15); d.rounded_rectangle([x, y0 + h * .45, x + k * 0.08, y0 + h * .6], radius=k * .01, fill=(250, 196, 40, 255))
        sh = Image.new('RGBA', (N, N), (0, 0, 0, 0)); ImageDraw.Draw(sh).ellipse([k * .1, y0 + h * .7, k * .9, y0 + h * 1.25], fill=(0, 0, 0, 90))
        im.alpha_composite(sh.filter(ImageFilter.GaussianBlur(k * .02))); im.alpha_composite(rd)
    # extrusion (depth) down-right, same hue darker
    depth = int(k * 0.032)
    for i in range(depth, 0, -1):
        im.alpha_composite(solid(ImageChops.offset(rim, int(i * .5), i), dk(col, 0.5 + 0.15 * (1 - i / depth))))
    # gold rim, lit from top-left
    hr = np.array(rim.filter(ImageFilter.GaussianBlur(k * .008)), dtype=np.float32) / 255
    gy, gx = np.gradient(hr); L = np.clip((gx * 0.6 + gy * 0.8) * k * 0.04, -1, 1)
    g = np.array((214, 158, 40), dtype=np.float32) * (1 + 0.45 * L[..., None])
    im.alpha_composite(Image.fromarray(np.dstack([np.clip(g, 0, 255), np.array(rim, dtype=np.float32)]).astype(np.uint8), 'RGBA'))
    # face: inflated (height = sqrt of distance to edge via repeated erosion), lit from top-left, glossy
    acc = np.zeros((N, N), np.float32); e = m; st = max(3, int(k * .006) | 1); steps = 14
    for _ in range(steps): acc += np.array(e, dtype=np.float32) / 255; e = e.filter(ImageFilter.MinFilter(st))
    h = np.sqrt(acc / steps); h = np.array(Image.fromarray((h * 255).astype(np.uint8)).filter(ImageFilter.GaussianBlur(k * .004)), dtype=np.float32) / 255
    gy, gx = np.gradient(h); sc = k * 0.06; nx, ny, nz = -gx * sc, -gy * sc, np.ones_like(h)
    n = np.sqrt(nx * nx + ny * ny + nz * nz); nx, ny, nz = nx / n, ny / n, nz / n
    lx, ly, lz = -0.42, -0.62, 0.66; dif = np.clip(nx * lx + ny * ly + nz * lz, 0, 1)
    hx, hy, hz = lx, ly, lz + 1; hn = np.sqrt(hx * hx + hy * hy + hz * hz); spec = np.clip((nx * hx + ny * hy + nz * hz) / hn, 0, 1) ** 24
    c = np.array(col, dtype=np.float32)
    face = c * (0.55 + 0.6 * dif[..., None]) + 255 * 0.75 * spec[..., None]
    a = np.array(m, dtype=np.float32)
    im.alpha_composite(Image.fromarray(np.dstack([np.clip(face, 0, 255), a]).astype(np.uint8), 'RGBA'))
    return im

def make(N, col, **kw):
    return art(N * 3, col, **kw).resize((N, N), Image.LANCZOS)

COLORS = [('١ تركواز', (20, 160, 168)), ('٢ برتقالي', (236, 110, 28)), ('٣ أصفر غامق', (214, 150, 20)), ('٤ أخضر يافطات', (22, 140, 80)), ('٥ أزرق يافطات', (30, 100, 190)), ('٦ أحمر طوبي', (190, 58, 40))]
if __name__ == '__main__':
    N = 260; lab = ImageFont.truetype(os.path.join(R, 'fonts/Plex.ttf'), 24); W = 3
    sheet = Image.new('RGBA', (W * N * 2, 2 * (N + 40)), (255, 255, 255, 255)); d = ImageDraw.Draw(sheet)
    for i, (name, c) in enumerate(COLORS):
        r, ci = divmod(i, W); x0 = (W - 1 - ci) * N * 2; y0 = r * (N + 40)
        d.rectangle([x0, y0, x0 + N, y0 + N], fill=(242, 228, 206)); d.rectangle([x0 + N, y0, x0 + 2 * N, y0 + N], fill=(26, 34, 50))
        w = make(N, c); sheet.alpha_composite(w, (x0, y0)); sheet.alpha_composite(w, (x0 + N, y0))
        d.text((x0 + N, y0 + N + 6), name, font=lab, fill=(20, 20, 20), direction='rtl', language='ar', anchor='ma')
    sheet.save(os.path.join(os.path.dirname(R), 'sekkati/ai-review/icon-3d.png'))
