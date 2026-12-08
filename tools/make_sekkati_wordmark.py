"""v84 (user): just the word, nothing behind it, dark yellow, folk lettering with many teeth (Lalezar). WORD_ONLY below.
سكّتي icon v2 (user request): just the word «سكّتي» big, hand-painted street-sign feel (Lalezar),
and «سكة السلامة» small under it, on Egyptian road-sign green. Writes PWA icons + Android launcher icons."""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import os
R = os.path.dirname(os.path.abspath(__file__)); ROOT = os.path.dirname(R)
GREEN = (14, 107, 69); GREEN2 = (9, 82, 52); CREAM = (255, 250, 236); SUB = (255, 226, 150); MUSTARD = (200, 144, 26); OUTL = (40, 26, 4)
WORD_ONLY = True
BIG = ImageFont.truetype(os.path.join(R, 'fonts/Lalezar.ttf'), 10)
def font(f, s): return ImageFont.truetype(os.path.join(R, 'fonts', f), s)

def word(N, scale=1.0, **_):
    im = Image.new('RGBA', (N, N), (0, 0, 0, 0)); d = ImageDraw.Draw(im); k = N * scale
    big = font('Lalezar.ttf', int(k * 0.5)); t = 'سكّتي'
    b = d.textbbox((0, 0), t, font=big, direction='rtl', language='ar')
    if b[2] - b[0] > k * 0.86: big = font('Lalezar.ttf', int(k * 0.5 * k * 0.86 / (b[2] - b[0]))); b = d.textbbox((0, 0), t, font=big, direction='rtl', language='ar')
    x, y = N / 2 - (b[2] - b[0]) / 2 - b[0], N / 2 - (b[3] - b[1]) / 2 - b[1]
    sh = Image.new('RGBA', (N, N), (0, 0, 0, 0)); ImageDraw.Draw(sh).text((x + k * .012, y + k * .02), t, font=big, fill=(0, 0, 0, 110), direction='rtl', language='ar')
    im.alpha_composite(sh.filter(ImageFilter.GaussianBlur(k * 0.01)))
    d.text((x, y), t, font=big, fill=MUSTARD + (255,), direction='rtl', language='ar', stroke_width=max(1, int(k * 0.012)), stroke_fill=OUTL + (255,))
    return im

def art(N, scale=1.0, bg=True, border=True):
    if WORD_ONLY: return word(N, scale)
    im = Image.new('RGBA', (N, N), (0, 0, 0, 0))
    if bg:
        g = Image.new('RGBA', (N, N)); d = ImageDraw.Draw(g)
        for y in range(N): d.line([(0, y), (N, y)], fill=tuple(int(GREEN[i] + (GREEN2[i] - GREEN[i]) * y / N) for i in range(3)) + (255,))
        im.alpha_composite(g)
    d = ImageDraw.Draw(im); k = N * scale
    if border:   # thin white inner frame like a road sign
        m = N / 2 - k * 0.40; w = max(2, int(k * 0.018))
        d.rounded_rectangle([m, m, N - m, N - m], radius=k * 0.08, outline=CREAM + (235,), width=w)
    big = font('Lalezar.ttf', int(k * (0.32 if border else 0.36))); sub = font('Plex.ttf', int(k * 0.085))
    t1, t2 = 'سكّتي', 'سكة السلامة'
    b1 = d.textbbox((0, 0), t1, font=big, direction='rtl', language='ar'); b2 = d.textbbox((0, 0), t2, font=sub, direction='rtl', language='ar')
    w1, h1 = b1[2] - b1[0], b1[3] - b1[1]; w2, h2 = b2[2] - b2[0], b2[3] - b2[1]; gap = k * 0.04
    top = N / 2 - (h1 + gap + h2) / 2
    x1, y1 = N / 2 - w1 / 2 - b1[0], top - b1[1]; x2, y2 = N / 2 - w2 / 2 - b2[0], top + h1 + gap - b2[1]
    sh = Image.new('RGBA', (N, N), (0, 0, 0, 0)); sd = ImageDraw.Draw(sh); o = k * 0.012
    sd.text((x1 + o, y1 + o * 1.5), t1, font=big, fill=(0, 0, 0, 120), direction='rtl', language='ar')
    im.alpha_composite(sh.filter(ImageFilter.GaussianBlur(k * 0.006)))
    d.text((x1, y1), t1, font=big, fill=CREAM + (255,), direction='rtl', language='ar')
    d.text((x2, y2), t2, font=sub, fill=SUB + (255,), direction='rtl', language='ar')
    return im

def rounded(im, r):
    m = Image.new('L', im.size, 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, im.size[0] - 1, im.size[1] - 1], radius=r, fill=255)
    out = Image.new('RGBA', im.size, (0, 0, 0, 0)); out.paste(im, (0, 0), m); return out

def circle(im):
    m = Image.new('L', im.size, 0); ImageDraw.Draw(m).ellipse([0, 0, im.size[0] - 1, im.size[1] - 1], fill=255)
    out = Image.new('RGBA', im.size, (0, 0, 0, 0)); out.paste(im, (0, 0), m); return out

SS = 4
def make(N, **kw): return art(N * SS, **kw).resize((N, N), Image.LANCZOS)
S = os.path.join(ROOT, 'sekkati')
make(512, scale=1.0).save(os.path.join(S, 'icon-512.png'))
make(192, scale=1.0).save(os.path.join(S, 'icon-192.png'))
make(512, scale=0.8, border=False).save(os.path.join(S, 'icon-maskable-512.png'))
Image.alpha_composite(Image.new('RGBA', (180, 180), (20, 20, 22, 255)), make(180, scale=1.0)).convert('RGB').save(os.path.join(S, 'apple-touch-icon.png'))
RES = os.path.join(ROOT, 'sekkati-android/android/app/src/main/res')
for dpi, n, fg in [('mdpi', 48, 108), ('hdpi', 72, 162), ('xhdpi', 96, 216), ('xxhdpi', 144, 324), ('xxxhdpi', 192, 432)]:
    P = os.path.join(RES, 'mipmap-' + dpi)
    (make(n, scale=1.0) if WORD_ONLY else rounded(make(n, scale=1.0, border=False), n * 0.18)).save(os.path.join(P, 'ic_launcher.png'))
    (make(n, scale=1.0) if WORD_ONLY else circle(make(n, scale=0.86, border=False))).save(os.path.join(P, 'ic_launcher_round.png'))
    make(fg, scale=0.66, bg=False, border=False).save(os.path.join(P, 'ic_launcher_foreground.png'))
sheet = Image.new('RGBA', (900, 300), (240, 240, 240, 255)); ImageDraw.Draw(sheet).rectangle([450, 0, 900, 300], fill=(30, 40, 60, 255))
sheet.alpha_composite(make(256), (20, 22)); sheet.alpha_composite(circle(make(160, scale=0.86, border=False)), (310, 70))
sheet.alpha_composite(rounded(make(96, border=False), 17), (510, 102)); sheet.alpha_composite(rounded(make(48, border=False), 9), (650, 126))
sheet.save('/tmp/claude-0/s/278991014083/scratchpad/sheet.png')
