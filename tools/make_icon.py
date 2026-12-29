#!/usr/bin/env python3
"""Tap Privacy icona C: tre toggle fotocamera/microfono/posizione."""
from PIL import Image, ImageDraw
from pathlib import Path
import math

ROOT = Path(__file__).resolve().parents[1]
RES = ROOT / "app/src/main/res"
BG = (4, 48, 68, 255)          # teal scuro sample C
COLORS = [(111, 205, 214, 255), (105, 194, 132, 255), (105, 194, 132, 255)]
KNOBS = [(205, 242, 240, 255), (205, 239, 196, 255), (205, 239, 196, 255)]
WHITE = (255, 255, 255, 255)
SS = 4  # supersampling

def glyph(d, kind, cx, cy, s, color, hole):
    """s = altezza glifo circa."""
    if kind == 0:  # fotocamera
        w, h = s * 1.35, s * 0.92
        d.rounded_rectangle([cx-w/2, cy-h/2, cx+w/2, cy+h/2], radius=s*0.16, fill=color)
        d.rounded_rectangle([cx-s*0.28, cy-h/2-s*0.16, cx+s*0.28, cy-h/2+s*0.10], radius=s*0.08, fill=color)
        r = s * 0.27
        d.ellipse([cx-r, cy-r, cx+r, cy+r], fill=hole)
        r2 = s * 0.13
        d.ellipse([cx-r2, cy-r2, cx+r2, cy+r2], fill=color)
    elif kind == 1:  # microfono
        w = s * 0.42
        d.rounded_rectangle([cx-w/2, cy-s*0.52, cx+w/2, cy+s*0.18], radius=w/2, fill=color)
        d.arc([cx-s*0.34, cy-s*0.28, cx+s*0.34, cy+s*0.40], start=15, end=165,
              fill=color, width=max(2, int(s*0.11)))
        d.line([cx, cy+s*0.34, cx, cy+s*0.52], fill=color, width=max(2, int(s*0.11)))
        d.line([cx-s*0.24, cy+s*0.54, cx+s*0.24, cy+s*0.54], fill=color, width=max(2, int(s*0.11)))
    else:  # posizione
        r = s * 0.34
        top = cy - s * 0.52
        d.ellipse([cx-r, top, cx+r, top+2*r], fill=color)
        d.polygon([(cx-r*0.82, top+r*1.25), (cx+r*0.82, top+r*1.25), (cx, cy+s*0.58)], fill=color)
        hr = s * 0.15
        d.ellipse([cx-hr, top+r-hr, cx+hr, top+r+hr], fill=hole)

def toggles(size, width_frac, height_frac, centers, mono=False):
    """Layer trasparente con tre toggle. mono: silhouette bianca, buchi trasparenti."""
    S = size * SS
    img = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    w, h = S * width_frac, S * height_frac
    x0 = (S - w) / 2
    holes = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    hd = ImageDraw.Draw(holes)
    for i, cf in enumerate(centers):
        cy = S * cf
        col = WHITE if mono else COLORS[i]
        d.rounded_rectangle([x0, cy-h/2, x0+w, cy+h/2], radius=h/2, fill=col)
        kr = h * 0.40
        kx = x0 + w - h/2
        if mono:
            hd.ellipse([kx-kr, cy-kr, kx+kr, cy+kr], fill=(0, 0, 0, 255))
            glyph(hd, i, x0 + h*0.52, cy, h*0.52, (0, 0, 0, 255), (0, 0, 0, 0))
        else:
            d.ellipse([kx-kr, cy-kr, kx+kr, cy+kr], fill=KNOBS[i])
            glyph(d, i, x0 + h*0.52, cy, h*0.52, WHITE, COLORS[i])
    if mono:
        # buca knob+glifi: alpha destino meno alpha buchi
        a = img.split()[3]
        ha = holes.split()[3]
        from PIL import ImageChops
        img.putalpha(ImageChops.subtract(a, ha))
    return img.resize((size, size), Image.LANCZOS)

def solid(size, color=BG):
    return Image.new("RGBA", (size, size), color)

def legacy(size, round_=False):
    img = solid(size * SS)
    fg = toggles(size * SS // SS, 0.60, 0.155, (0.30, 0.50, 0.70))
    # toggles() gia' supersampla internamente: ricomponi a size*SS
    fg = toggles(size, 0.60, 0.155, (0.30, 0.50, 0.70)).resize((size*SS, size*SS), Image.LANCZOS)
    img.alpha_composite(fg)
    img = img.resize((size, size), Image.LANCZOS)
    if round_:
        mask = Image.new("L", (size*SS, size*SS), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size*SS-1, size*SS-1], fill=255)
        out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        out.paste(img, (0, 0), mask.resize((size, size), Image.LANCZOS))
        return out
    return img

# Adaptive 432: foreground dentro safe zone, background pieno
(RES / "drawable-nodpi").mkdir(parents=True, exist_ok=True)
solid(432).save(RES / "drawable-nodpi/ic_launcher_background.png")
toggles(432, 0.51, 0.13, (0.333, 0.50, 0.667)).save(RES / "drawable-nodpi/ic_launcher_foreground.png")
toggles(432, 0.51, 0.13, (0.333, 0.50, 0.667), mono=True).save(RES / "drawable-nodpi/ic_launcher_monochrome.png")

# Dinamica Monet: sfondo menta chiaro, silhouette teal, monochrome per icone a tema
solid(432, (190, 226, 214, 255)).save(RES / "drawable-nodpi/ic_launcher_dynamic_background.png")
_dyn = toggles(432, 0.51, 0.13, (0.333, 0.50, 0.667), mono=True)
_teal = Image.new("RGBA", (432, 432), (4, 48, 68, 255)); _teal.putalpha(_dyn.split()[3])
_teal.save(RES / "drawable-nodpi/ic_launcher_dynamic_foreground.png")
_dyn.save(RES / "drawable-nodpi/ic_launcher_dynamic_monochrome.png")

for folder, size in [("mipmap-mdpi",48),("mipmap-hdpi",72),("mipmap-xhdpi",96),
                     ("mipmap-xxhdpi",144),("mipmap-xxxhdpi",192)]:
    (RES / folder).mkdir(parents=True, exist_ok=True)
    legacy(size).save(RES / folder / "ic_launcher.png")
    legacy(size, round_=True).save(RES / folder / "ic_launcher_round.png")

# Verifica maschere: adaptive compositata sotto cerchio/squircle/quadrato + monochrome
comp = solid(432); comp.alpha_composite(toggles(432, 0.51, 0.13, (0.333, 0.50, 0.667)))
sheet = Image.new("RGBA", (432*4 + 50, 482), (24, 24, 28, 255))
for i, radius in enumerate([216, 110, 60]):
    mask = Image.new("L", (432, 432), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, 431, 431], radius=radius, fill=255)
    tile = Image.new("RGBA", (432, 432), (0, 0, 0, 0)); tile.paste(comp, (0, 0), mask)
    sheet.alpha_composite(tile, (10 + i*442, 10))
mono = Image.new("RGBA", (432, 432), (180, 220, 210, 255))
mono.alpha_composite(toggles(432, 0.51, 0.13, (0.333, 0.50, 0.667), mono=True))
mask = Image.new("L", (432, 432), 0)
ImageDraw.Draw(mask).ellipse([0, 0, 431, 431], fill=255)
tile = Image.new("RGBA", (432, 432), (0, 0, 0, 0)); tile.paste(mono, (0, 0), mask)
sheet.alpha_composite(tile, (10 + 3*442, 10))
out = Path.home() / "workspace/your_files/TapPrivacy-icona-maschere-verifica.png"
sheet.save(out)
print("icona C generata:", out)
