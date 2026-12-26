#!/usr/bin/env python3
"""
ArcSkin Texture Pack Generator
Generates minimalist dark-blue glowing Arcaea gameplay skin textures matching
the web simulator (arcaea-sim) aesthetic at exact native Arcaea dimensions.
"""

import math
import os
import random
import sys
from PIL import Image, ImageDraw, ImageFilter, ImageFont


def clamp_u8(v: float) -> int:
    return max(0, min(255, int(round(v))))


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def lerp_rgba(c0, c1, t: float):
    t = max(0.0, min(1.0, t))
    return tuple(clamp_u8(lerp(c0[i], c1[i], t)) for i in range(4))


def load_font(size: int, bold: bool = True):
    candidates = [
        r"C:\Windows\Fonts\segoeuib.ttf" if bold else r"C:\Windows\Fonts\segoeui.ttf",
        r"C:\Windows\Fonts\bahnschrift.ttf",
        r"C:\Windows\Fonts\arialbd.ttf" if bold else r"C:\Windows\Fonts\arial.ttf",
        r"C:\Windows\Fonts\consolab.ttf",
    ]
    for path in candidates:
        if os.path.exists(path):
            try:
                return ImageFont.truetype(path, size)
            except Exception:
                pass
    return ImageFont.load_default()


# ---------------------------------------------------------------------------
# 1. Ground Tap Note (247x64)
# ---------------------------------------------------------------------------
def make_tap_note(dark_variant: bool = False) -> Image.Image:
    W, H = 247, 64
    # Render at 2x for crisp anti-aliasing then downsample
    S = 2
    w, h = W * S, H * S
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))

    # Subtle outer cool-blue glow
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    glow_col = (95, 180, 255, 145) if not dark_variant else (85, 170, 255, 155)
    gd.rounded_rectangle([4, 4, w - 5, h - 5], radius=16, fill=glow_col)
    glow = glow.filter(ImageFilter.GaussianBlur(radius=6))
    im.alpha_composite(glow)

    # Main beveled ice-white block
    pad_x, pad_y = 8, 8
    inner_w, inner_h = w - 2 * pad_x, h - 2 * pad_y
    body = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    bpx = body.load()

    top_c = (255, 255, 255, 255)
    mid_c = (232, 246, 255, 255) if not dark_variant else (222, 241, 255, 255)
    low_c = (158, 206, 255, 255) if not dark_variant else (132, 192, 255, 255)
    lip_c = (94, 162, 248, 255) if not dark_variant else (76, 148, 244, 255)

    for y in range(pad_y, h - pad_y):
        ty = (y - pad_y) / max(1, inner_h - 1)
        if ty < 0.28:
            row_col = lerp_rgba(top_c, mid_c, ty / 0.28)
        elif ty < 0.78:
            row_col = lerp_rgba(mid_c, low_c, (ty - 0.28) / 0.50)
        else:
            row_col = lerp_rgba(low_c, lip_c, (ty - 0.78) / 0.22)
        for x in range(pad_x, w - pad_x):
            # Gentle horizontal highlight toward center
            nx = abs((x - w * 0.5) / (inner_w * 0.5))
            boost = (1.0 - nx * nx) * 14.0
            bpx[x, y] = (
                clamp_u8(row_col[0] + boost),
                clamp_u8(row_col[1] + boost),
                clamp_u8(row_col[2] + boost * 0.6),
                255,
            )

    # Rounded mask for body
    mask = Image.new("L", (w, h), 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle([pad_x, pad_y, w - pad_x - 1, h - pad_y - 1], radius=14, fill=255)
    body.putalpha(mask)
    im.alpha_composite(body)

    # Specular top bevel bar & crisp white border + subtle side bevels
    ov = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    od = ImageDraw.Draw(ov)
    # Crisp upper specular highlight strip
    od.rounded_rectangle(
        [pad_x + 12, pad_y + 6, w - pad_x - 13, pad_y + 20],
        radius=6,
        fill=(255, 255, 255, 190),
    )
    # Center diamond micro-accent (minimalist)
    cx, cy = w // 2, h // 2
    od.polygon(
        [(cx, cy - 10), (cx + 16, cy), (cx, cy + 10), (cx - 16, cy)],
        fill=(255, 255, 255, 110),
    )
    # Crisp outer rim
    od.rounded_rectangle(
        [pad_x, pad_y, w - pad_x - 1, h - pad_y - 1],
        radius=14,
        outline=(235, 248, 255, 255),
        width=4,
    )
    # Subtle dark-blue bottom edge separator so dense jack streams stay super legible
    od.line(
        [(pad_x + 12, h - pad_y - 2), (w - pad_x - 13, h - pad_y - 2)],
        fill=(32, 74, 148, 175),
        width=3,
    )
    im.alpha_composite(ov)

    return im.resize((W, H), Image.LANCZOS)


# ---------------------------------------------------------------------------
# 2. Ground Hold Note (247x379)
# ---------------------------------------------------------------------------
def make_hold_note(highlight: bool = False, dark_variant: bool = False) -> Image.Image:
    W, H = 247, 379
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()

    # Horizontal translucent ribbon matching web simulator Hold style
    for x in range(W):
        nx = abs((x - (W - 1) * 0.5) / ((W - 1) * 0.5))  # 0 at center, 1 at edge
        if highlight:
            # Actively held Hold: luminous bright ice-white glow
            edge_c = (146, 218, 255, 250)
            mid_c = (224, 245, 255, 250)
            core_c = (255, 255, 255, 255)
        elif dark_variant:
            # Unheld Hold (Conflict): balanced clean sapphire translucent ribbon
            edge_c = (78, 142, 236, 210)
            mid_c = (148, 198, 248, 208)
            core_c = (222, 240, 255, 236)
        else:
            # Unheld Hold (Light): balanced clean sky-blue translucent ribbon
            edge_c = (86, 154, 244, 214)
            mid_c = (160, 208, 250, 212)
            core_c = (228, 244, 255, 238)

        if nx > 0.96:
            # Crisp thin outer edge anti-alias
            t = (nx - 0.96) / 0.04
            col = (
                clamp_u8(lerp(edge_c[0] + 40, edge_c[0], t)),
                clamp_u8(lerp(edge_c[1] + 35, edge_c[1], t)),
                255,
                clamp_u8(lerp(245, 70, t)),
            )
        elif nx > 0.88:
            # Crisp luminous side rail
            t = (nx - 0.88) / 0.08
            col = lerp_rgba(edge_c, (218, 242, 255, 245), t)
        elif nx > 0.14:
            # Smooth glowing ribbon body
            t = (nx - 0.14) / 0.74
            col = lerp_rgba(mid_c, edge_c, t ** 1.35)
        else:
            # Bright vertical white center core
            t = nx / 0.14
            col = lerp_rgba(core_c, mid_c, t ** 1.6)

        for y in range(H):
            # Subtle vertical sheen (seamless tiling friendly)
            r, g, b, a = col
            if y < 6 or y >= H - 6:
                cap = 1.0 - min(y, H - 1 - y) / 6.0
                r = clamp_u8(r + cap * 32)
                g = clamp_u8(g + cap * 28)
                b = clamp_u8(b + cap * 18)
                a = clamp_u8(min(255, a + cap * 24))
            px[x, y] = (r, g, b, a)

    return im


# ---------------------------------------------------------------------------
# 3. 3D Arctap Sky Note Texture (models/tap_l.png & tap_d.png, 247x340)
# ---------------------------------------------------------------------------
def make_arctap_tex(dark_variant: bool = False) -> Image.Image:
    W, H = 247, 340
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()

    # Pale sky-blue crystalline bevel (clearly distinct from ice-white Ground Tap)
    c_tl = (182, 228, 255, 255) if not dark_variant else (164, 218, 255, 255)
    c_mid = (128, 196, 252, 255) if not dark_variant else (110, 184, 248, 255)
    c_br = (86, 160, 236, 255) if not dark_variant else (74, 148, 228, 255)

    for y in range(H):
        ty = y / max(1, H - 1)
        for x in range(W):
            tx = x / max(1, W - 1)
            diag = 0.55 * ty + 0.45 * tx
            if diag < 0.5:
                col = lerp_rgba(c_tl, c_mid, diag * 2.0)
            else:
                col = lerp_rgba(c_mid, c_br, (diag - 0.5) * 2.0)

            # Subtle vertical center light-seam (matches Arcaea UV symmetry)
            dx = abs(x - W * 0.5)
            if dx < 10:
                s = (1.0 - dx / 10.0) ** 2
                col = (
                    clamp_u8(col[0] + s * 58),
                    clamp_u8(col[1] + s * 46),
                    clamp_u8(col[2] + s * 22),
                    255,
                )

            # Crisp bright ice-blue frame on all 4 edges (maps cleanly onto every cube face)
            d_edge = min(x, W - 1 - x, y, H - 1 - y)
            if d_edge < 10:
                ef = (1.0 - d_edge / 10.0) ** 1.3
                col = lerp_rgba(col, (238, 250, 255, 255), ef * 0.92)
            elif d_edge < 16:
                # Inner crisp micro-bevel line
                bf = 1.0 - abs(d_edge - 12.5) / 3.5
                col = lerp_rgba(col, (62, 134, 216, 255), bf * 0.42)

            px[x, y] = col

    return im


# ---------------------------------------------------------------------------
# 4. Track Floor (1024x256)
# ---------------------------------------------------------------------------
def make_track(variant: str = "normal") -> Image.Image:
    W, H = 1024, 256
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()

    # Deep midnight navy matching web simulator (#01040a .. #090f1f)
    # Slight tint differences for special variants while keeping cohesive web-sim identity
    if variant == "black":
        base_edge = (2, 5, 12, 236)
        base_mid = (5, 11, 24, 230)
        rail_bg = (8, 18, 38, 242)
        rail_glow = (128, 194, 255, 255)
    elif variant == "colorless":
        base_edge = (5, 10, 22, 212)
        base_mid = (10, 18, 36, 206)
        rail_bg = (14, 26, 52, 228)
        rail_glow = (170, 214, 255, 255)
    else:
        base_edge = (3, 7, 17, 224)
        base_mid = (7, 14, 30, 216)
        rail_bg = (10, 22, 46, 236)
        rail_glow = (118, 188, 255, 255)

    rail_w = 36

    # Precompute 1D horizontal profile (seamless vertically!)
    row = [None] * W
    for x in range(W):
        dist_rail = min(x, W - 1 - x)
        if dist_rail < rail_w:
            # Outer glass rail
            col = rail_bg
            # Crisp inner border of rail (x=33..35 and x=988..990)
            inner_d = abs(dist_rail - (rail_w - 2))
            if inner_d < 3.5:
                f = (1.0 - inner_d / 3.5) ** 1.4
                col = lerp_rgba(col, rail_glow, f * 0.88)
            # Subtle outer rim (x=1..3)
            outer_d = abs(dist_rail - 2)
            if outer_d < 3.0:
                f = (1.0 - outer_d / 3.0) ** 1.5
                col = lerp_rgba(col, (145, 202, 255, 245), f * 0.55)
            # Outer edge feather at x=0 and x=1023
            if dist_rail == 0:
                col = (col[0], col[1], col[2], clamp_u8(col[3] * 0.65))
        else:
            # 4-lane track surface
            nx = abs((x - W * 0.5) / (W * 0.5 - rail_w))  # 0 center .. 1 inner rail
            col = lerp_rgba(base_mid, base_edge, nx ** 1.5)
            # Soft inward glow from the outer rails
            from_rail = dist_rail - rail_w
            if from_rail < 24:
                g = (1.0 - from_rail / 24.0) ** 2.2
                col = lerp_rgba(col, (56, 128, 230, 235), g * 0.24)
            # Very subtle baked lane guide lines at 1/4, 2/4, 3/4 of inner track
            inner_x = x - rail_w
            inner_span = W - 2 * rail_w
            for k in (1, 2, 3):
                lx = inner_span * k / 4.0
                dl = abs(inner_x - lx)
                if dl < 2.2:
                    lf = (1.0 - dl / 2.2) ** 1.5
                    col = lerp_rgba(col, (150, 198, 255, 235), lf * 0.24)
        row[x] = col

    for y in range(H):
        # Tiny vertical shimmer wave (seamless period H) for glass depth
        wave = math.sin(2.0 * math.pi * y / H) * 2.0
        for x in range(W):
            r, g, b, a = row[x]
            px[x, y] = (
                clamp_u8(r + wave * 0.4),
                clamp_u8(g + wave * 0.6),
                clamp_u8(b + wave),
                a,
            )

    return im


# ---------------------------------------------------------------------------
# 5. Track Lane Divider (12x796)
# ---------------------------------------------------------------------------
def make_lane_divider() -> Image.Image:
    W, H = 12, 796
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    cx = (W - 1) * 0.5
    for y in range(H):
        # Fade gently at top (far horizon)
        vf = min(1.0, y / 180.0)
        for x in range(W):
            dx = abs(x - cx) / cx
            if dx < 0.25:
                a = 155 * vf
                col = (198, 228, 255, clamp_u8(a))
            else:
                g = max(0.0, 1.0 - (dx - 0.25) / 0.75) ** 2.2
                col = (120, 185, 255, clamp_u8(90 * g * vf))
            px[x, y] = col
    return im


# ---------------------------------------------------------------------------
# 6. Extra Lane (1x1000)
# ---------------------------------------------------------------------------
def make_extralane(dark: bool = False) -> Image.Image:
    W, H = 1, 1000
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    c_top = (8, 16, 34, 150) if not dark else (5, 11, 25, 165)
    c_bot = (3, 7, 17, 215) if not dark else (2, 5, 13, 225)
    for y in range(H):
        t = y / max(1, H - 1)
        px[0, y] = lerp_rgba(c_top, c_bot, t)
    return im


# ---------------------------------------------------------------------------
# 7. Critical / Judgement Line (1x27)
# ---------------------------------------------------------------------------
def make_critical_line(extra: bool = False) -> Image.Image:
    W, H = 1, 27
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    cy = (H - 1) * 0.5
    for y in range(H):
        d = abs(y - cy) / cy  # 0 center .. 1 edge
        if d < 0.18:
            col = (255, 255, 255, 255)
        elif d < 0.42:
            t = (d - 0.18) / 0.24
            col = lerp_rgba((240, 250, 255, 255), (126, 200, 255, 215), t)
        else:
            t = min(1.0, (d - 0.42) / 0.58)
            a = (max(0.0, 1.0 - t) ** 2.1) * (215 if not extra else 190)
            col = (94, 178, 255, clamp_u8(a))
        px[0, y] = col
    return im


# ---------------------------------------------------------------------------
# 8. Lane Hit Beam (1x256) — clean minimalist translucent press sheen
# ---------------------------------------------------------------------------
def make_lane_hit() -> Image.Image:
    W, H = 1, 256
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    for y in range(H):
        # y=0 top (far), y=255 bottom (at judgement line)
        t = y / max(1, H - 1)
        a = (t ** 2.1) * 155.0
        col = lerp_rgba((68, 152, 255, 0), (190, 234, 255, 160), t)
        px[0, y] = (col[0], col[1], col[2], clamp_u8(a))
    return im


# ---------------------------------------------------------------------------
# 9. Background Lower Glow (1x303 / 1x394)
# ---------------------------------------------------------------------------
def make_bg_glow(height: int) -> Image.Image:
    im = Image.new("RGBA", (1, height), (0, 0, 0, 0))
    px = im.load()
    for y in range(height):
        t = y / max(1, height - 1)
        # Subtle deep-blue horizon mist near bottom
        a = (t ** 1.8) * 145.0
        col = lerp_rgba((6, 18, 42, 0), (16, 46, 98, 145), t)
        px[0, y] = (col[0], col[1], col[2], clamp_u8(a))
    return im


# ---------------------------------------------------------------------------
# 10. Arc Body Ribbon (247x340) & ingame.png (1024x1)
#     Matches web simulator: crisp, solid, clean flat-luminous colored ribbon
#     without muddy dark borders or heavy gray shading.
# ---------------------------------------------------------------------------
def make_arc_body(highlight: bool = False) -> Image.Image:
    """
    247x340 Arc ribbon texture (shared by 3D solid Arcs & gray trace skylines).
    Must stay 100% solid across the full width (no alpha=0 cutouts, which punch
    hollow holes into the 3D prism faces).

    Balanced official-like contrast between UNHELD vs ACTIVELY HELD arcs:
      - arc_body.png (highlight=False): clean, vivid ~78-84% luminance ribbon
        (RGB ~192-216, alpha ~230) so approaching / unheld arcs stay bright & readable.
      - arc_body_hi.png (highlight=True): crisp full-brightness luminous ribbon
        (RGB 244-255, alpha 255 + bright white center seam & outer highlight rails),
        giving a natural ~18% brightness & white-rim pop when held.
    """
    W, H = 247, 340
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    half = (W - 1) * 0.5  # 123.0
    for x in range(W):
        nx = abs((x - half) / half)  # 0 at center seam (x=123), 1 at outer edges (x=0, 246)
        if x == 0 or x == W - 1:
            col = (245, 252, 255, 205) if highlight else (182, 192, 208, 145)
        elif highlight:
            # Actively held arc: full-brightness white-luminous body with crisp center seam & edges
            if nx < 0.08:
                col = (255, 255, 255, 255)
            elif nx > 0.74:
                t = (nx - 0.74) / 0.26
                v = clamp_u8(lerp(244, 255, t ** 0.75))
                col = (v, v, 255, 255)
            else:
                t = (nx - 0.08) / 0.66
                v = clamp_u8(lerp(252, 242, math.sin(t * math.pi)))
                col = (v, clamp_u8(min(255, v + 2)), 255, 255)
        else:
            # Unheld / approaching arc: clean vivid ~80% ribbon (natural official-like delta vs held)
            if nx < 0.06:
                t = nx / 0.06
                v = clamp_u8(lerp(218, 206, t))
                col = (v, clamp_u8(v + 3), clamp_u8(v + 7), 234)
            else:
                v = clamp_u8(lerp(206, 188, nx ** 1.15))
                col = (v, clamp_u8(v + 3), clamp_u8(v + 7), 228)
        for y in range(H):
            px[x, y] = col
    return im


def make_ingame_atlas() -> Image.Image:
    """
    Replaces img/ingame.png (1024x1) referenced by img/ingame.plist:
      arc_left.png  : x = 0..255   (3D arc left/shaded facet)
      arc_right.png : x = 257..512 (3D arc right/lit facet)
      hold.png      : x = 514..769
      grey.png      : x = 771
      white.png     : x = 773
    Removes vanilla dark muddy (59,59,59) outlines and deep gray shading so 3D
    Arcs render as clean, vibrant, crisp web-simulator ribbons.
    """
    W, H = 1024, 1
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()

    # arc_left (0..255): clean soft-shaded 3D facet (~76% luminance, natural depth without dark tint)
    for i in range(256):
        edge = min(i, 255 - i)
        if edge < 5:
            t = edge / 5.0
            a = clamp_u8(lerp(195, 248, t))
            v = clamp_u8(lerp(174, 194, t))
            px[i, 0] = (v, clamp_u8(v + 3), clamp_u8(v + 8), a)
        else:
            px[i, 0] = (194, 198, 206, 248)

    # arc_right (257..512): pure crisp luminous facet
    for i in range(256):
        edge = min(i, 255 - i)
        if edge < 6:
            t = edge / 6.0
            a = clamp_u8(lerp(215, 255, t))
            v = clamp_u8(lerp(226, 255, t))
            px[257 + i, 0] = (v, clamp_u8(min(255, v + 2)), 255, a)
        else:
            px[257 + i, 0] = (255, 255, 255, 255)

    # hold (514..769): clean bright hold mask without black edge artifacts
    for i in range(256):
        edge = min(i, 255 - i)
        if edge < 4:
            t = edge / 4.0
            px[514 + i, 0] = (210, 232, 255, clamp_u8(lerp(180, 255, t)))
        else:
            px[514 + i, 0] = (255, 255, 255, 255)

    # grey (771) and white (773)
    px[771, 0] = (210, 220, 235, 255)
    px[773, 0] = (255, 255, 255, 255)
    return im


# ---------------------------------------------------------------------------
# 10b. Sky Input Horizontal Line (img/air_input.png 1x51 & 1080/air_input.png 11520x59)
#      Matches web simulator's glowing pale ice-blue/white Sky Input beam.
# ---------------------------------------------------------------------------
def make_air_input_1d(height: int) -> Image.Image:
    im = Image.new("RGBA", (1, height), (0, 0, 0, 0))
    px = im.load()
    cy = (height - 1) * 0.5
    for y in range(height):
        d = abs(y - cy) / cy  # 0 at center .. 1 at top/bottom edge
        if d < 0.08:
            # Razor-sharp bright ice-white center beam
            col = (245, 252, 255, 255)
        elif d < 0.22:
            t = (d - 0.08) / 0.14
            col = lerp_rgba((232, 246, 255, 240), (146, 206, 255, 195), t)
        elif d < 0.55:
            t = (d - 0.22) / 0.33
            a = (max(0.0, 1.0 - t) ** 1.8) * 165.0
            col = (110, 184, 255, clamp_u8(a))
        else:
            t = min(1.0, (d - 0.55) / 0.45)
            a = (max(0.0, 1.0 - t) ** 2.2) * 32.0
            col = (90, 168, 255, clamp_u8(a))
        px[0, y] = col
    return im


def make_air_input_1080() -> Image.Image:
    # Exact 11520x59 matching assets/img/1080/air_input.png
    # Horizontally uniform clean ice-blue glowing beam (compresses to ~2 KB PNG)
    col_strip = make_air_input_1d(59)
    return col_strip.resize((11520, 59), Image.NEAREST)


# ---------------------------------------------------------------------------
# 11. Arc Cap Diamond Reticle (256x256 and 84x84, neutral white for tinting)
# ---------------------------------------------------------------------------
def make_arc_cap(size: int) -> Image.Image:
    S = 2
    sz = size * S
    im = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))
    cx = cy = sz / 2.0
    r_out = sz * 0.35
    r_in = sz * 0.19

    # Soft outer diamond halo
    halo = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))
    hd = ImageDraw.Draw(halo)
    hd.polygon(
        [(cx, cy - r_out), (cx + r_out, cy), (cx, cy + r_out), (cx - r_out, cy)],
        fill=(255, 255, 255, 110),
    )
    halo = halo.filter(ImageFilter.GaussianBlur(radius=sz * 0.04))
    im.alpha_composite(halo)

    # Faceted crystal quadrants (subtle shading for 3D crystal feel)
    d = ImageDraw.Draw(im)
    top = (cx, cy - r_out)
    right = (cx + r_out, cy)
    bot = (cx, cy + r_out)
    left = (cx - r_out, cy)
    ctr = (cx, cy)

    d.polygon([top, right, ctr], fill=(255, 255, 255, 215))
    d.polygon([top, left, ctr], fill=(235, 242, 250, 195))
    d.polygon([bot, right, ctr], fill=(220, 228, 240, 180))
    d.polygon([bot, left, ctr], fill=(195, 206, 222, 165))

    # Crisp outer diamond ring
    lw = max(2, int(round(sz * 0.025)))
    d.polygon([top, right, bot, left], outline=(255, 255, 255, 255), width=lw)

    # Bright inner diamond core
    d.polygon(
        [(cx, cy - r_in), (cx + r_in, cy), (cx, cy + r_in), (cx - r_in, cy)],
        fill=(255, 255, 255, 245),
    )

    return im.resize((size, size), Image.LANCZOS)


# ---------------------------------------------------------------------------
# 12. Vertical Height Indicator (51x1)
# ---------------------------------------------------------------------------
def make_height_indicator() -> Image.Image:
    W, H = 51, 1
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    cx = (W - 1) * 0.5
    for x in range(W):
        d = abs(x - cx) / cx
        if d < 0.14:
            col = (240, 250, 255, 240)
        elif d < 0.36:
            t = (d - 0.14) / 0.22
            col = lerp_rgba((215, 240, 255, 225), (120, 195, 255, 120), t)
        else:
            t = min(1.0, (d - 0.36) / 0.64)
            a = (max(0.0, 1.0 - t) ** 2.2) * 115.0
            col = (95, 175, 255, clamp_u8(a))
        px[x, 0] = col
    return im


# ---------------------------------------------------------------------------
# 13. Sky Input Label (130x39 & 165x51)
# ---------------------------------------------------------------------------
def make_skylabel(W: int, H: int) -> Image.Image:
    S = 2
    w, h = W * S, H * S
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    text = "SKY INPUT"
    font = load_font(int(h * 0.44), bold=True)

    # Measure text
    tmp = ImageDraw.Draw(im)
    bbox = tmp.textbbox((0, 0), text, font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    tx = (w - tw) / 2.0 - bbox[0]
    ty = (h - th) / 2.0 - bbox[1] - 1

    # Glow pass
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.text((tx, ty), text, font=font, fill=(92, 182, 255, 245))
    glow = glow.filter(ImageFilter.GaussianBlur(radius=5))
    im.alpha_composite(glow)

    # Subtle top & bottom hairline accents
    d = ImageDraw.Draw(im)
    d.line([(w * 0.12, h - 8), (w * 0.88, h - 8)], fill=(140, 206, 255, 165), width=2)
    # Crisp ice-white text
    d.text((tx, ty), text, font=font, fill=(238, 249, 255, 255))

    return im.resize((W, H), Image.LANCZOS)


# ---------------------------------------------------------------------------
# 14. Minimalist Judgement Sprites (114x108) — PURE / FAR / LOST
#     Matches web simulator's crisp, uncluttered italic typography with subtle glow.
# ---------------------------------------------------------------------------
def load_italic_font(size: int):
    candidates = [
        r"C:\Windows\Fonts\segoeuiz.ttf",   # Segoe UI Bold Italic
        r"C:\Windows\Fonts\arialbi.ttf",    # Arial Bold Italic
        r"C:\Windows\Fonts\segoeuib.ttf",
        r"C:\Windows\Fonts\arialbd.ttf",
    ]
    for path in candidates:
        if os.path.exists(path):
            try:
                return ImageFont.truetype(path, size)
            except Exception:
                pass
    return load_font(size, bold=True)


def make_hit_label(kind: str) -> Image.Image:
    W, H = 114, 108
    S = 2
    w, h = W * S, H * S
    im = Image.new("RGBA", (w, h), (0, 0, 0, 0))

    if kind == "pure":
        text = "PURE"
        glow_col = (128, 236, 255, 225)
        fg_top = (255, 255, 255, 255)
        fg_bot = (224, 248, 255, 255)
    elif kind == "far":
        text = "FAR"
        glow_col = (255, 168, 62, 185)
        fg_top = (255, 250, 224, 255)
        fg_bot = (255, 206, 118, 255)
    else:
        text = "LOST"
        glow_col = (255, 68, 116, 185)
        fg_top = (255, 224, 234, 255)
        fg_bot = (255, 134, 168, 255)

    font = load_italic_font(40)
    tmp = ImageDraw.Draw(im)
    bbox = tmp.textbbox((0, 0), text, font=font)
    tw, th = bbox[2] - bbox[0], bbox[3] - bbox[1]
    tx = (w - tw) / 2.0 - bbox[0]
    ty = (h - th) / 2.0 - bbox[1]

    # Tight, clean restrained outer glow (no cluttered side diamonds)
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.text((tx, ty), text, font=font, fill=glow_col)
    glow = glow.filter(ImageFilter.GaussianBlur(radius=4.5))
    im.alpha_composite(glow)

    # Crisp gradient-filled text via alpha mask
    tmask = Image.new("L", (w, h), 0)
    ImageDraw.Draw(tmask).text((tx, ty), text, font=font, fill=255)
    grad = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    gpx = grad.load()
    y0 = max(0, int(h * 0.5 - th * 0.55))
    y1 = min(h - 1, int(h * 0.5 + th * 0.55))
    for y in range(y0, y1 + 1):
        t = (y - y0) / max(1, y1 - y0)
        c = lerp_rgba(fg_top, fg_bot, t)
        for x in range(w):
            gpx[x, y] = c
    grad.putalpha(tmask)
    im.alpha_composite(grad)

    return im.resize((W, H), Image.LANCZOS)


# ---------------------------------------------------------------------------
# 15. Minimalist Hit Burst Spritesheets & Arc Particles
#     Replaces Arcaea's heavy purple explosions with arcaea-sim's crisp expanding
#     ice-white ring + 8 minimalist radial ticks + restrained cool-blue glow.
# ---------------------------------------------------------------------------
def render_minimal_hit_frame(
    cell_size: int,
    p: float,
    ring_rgb=(255, 255, 255),
    glow_rgb=(140, 238, 255),
    double_ring: bool = False,
    r_min_frac: float = 0.095,
    r_max_frac: float = 0.295,
) -> Image.Image:
    """
    Renders one super-sampled frame of the minimalist hit/hold ring:
    - Tap / Arctap default: balanced moderate radius (0.095 -> 0.295 of cell) so bursts
      stay super crisp and legible without bloating over adjacent lanes.
    - Hold / Challenge override: fuller official-scale radius (0.120 -> 0.355).
    """
    S = 2
    sz = cell_size * S
    cx = cy = sz * 0.5
    p = max(0.0, min(1.0, p))
    scale_k = r_max_frac / 0.295

    # Keep ring crisp & luminous through main expansion, then dissolve cleanly at tail
    fade = max(0.0, 1.0 - p) ** 1.08
    if p > 0.82:
        fade *= max(0.0, 1.0 - (p - 0.82) / 0.18)
    ease = 1.0 - (max(0.0, 1.0 - p) ** 2.25)

    r_min = sz * r_min_frac
    r_max = sz * r_max_frac
    R = lerp(r_min, r_max, ease)

    frame = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))

    # 1. Bright aqua-cyan luminous halo (clearly separates from deep navy/sapphire BG)
    glow = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    ga = clamp_u8(fade * 240.0)
    lw_glow = max(6, int(round(sz * 0.021 * scale_k)))
    if ga > 2:
        gd.ellipse([cx - R, cy - R, cx + R, cy + R], outline=(*glow_rgb, ga), width=lw_glow)
        # Clean impact flash on initial frames (p < 0.24)
        if p < 0.24:
            sp_f = (1.0 - p / 0.24) ** 1.45
            sr = sz * (0.052 + 0.032 * (1.0 - sp_f)) * scale_k
            gd.ellipse(
                [cx - sr, cy - sr, cx + sr, cy + sr],
                fill=(*glow_rgb, clamp_u8(sp_f * 218.0)),
            )
    glow = glow.filter(ImageFilter.GaussianBlur(radius=sz * 0.017 * scale_k))
    frame.alpha_composite(glow)

    # 2. Razor-crisp pure white primary ring + optional bright inner ring (for SFX arctaps)
    # Draw subtle horizontal impact flash on separate RGBA layer so it alpha-composites cleanly without cutting the ring
    if p < 0.15:
        flare = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))
        fd = ImageDraw.Draw(flare)
        hl = sz * (0.125 + 0.095 * (p / 0.15)) * scale_k
        ha = clamp_u8(((1.0 - p / 0.15) ** 1.55) * 205.0)
        if ha > 2:
            fd.line([(cx - hl, cy), (cx + hl, cy)], fill=(*ring_rgb, ha), width=max(2, int(round(sz * 0.0095 * scale_k))))
            frame.alpha_composite(flare)

    d = ImageDraw.Draw(frame)
    ra = clamp_u8(fade * 255.0)
    lw = max(3, int(round(sz * 0.0125 * scale_k)))
    if ra > 2:
        d.ellipse([cx - R, cy - R, cx + R, cy + R], outline=(*ring_rgb, ra), width=lw)

        if double_ring:
            R2 = R * 0.68
            ra2 = clamp_u8(fade * 215.0)
            lw2 = max(2, int(round(sz * 0.0085 * scale_k)))
            d.ellipse([cx - R2, cy - R2, cx + R2, cy + R2], outline=(*glow_rgb, ra2), width=lw2)

        # 8 crisp white radial tick marks intersecting the ring at 22.5° + k*45°
        ta = clamp_u8(fade * 240.0)
        tlw = max(2, int(round(sz * 0.0088 * scale_k)))
        tick_half = sz * 0.026 * scale_k * (1.0 - 0.24 * p)
        r0 = max(2.0, R - tick_half)
        r1 = R + tick_half
        for k in range(8):
            ang = k * (math.pi * 0.25) + (math.pi * 0.125)
            ca, sa = math.cos(ang), math.sin(ang)
            d.line(
                [(cx + ca * r0, cy + sa * r0), (cx + ca * r1, cy + sa * r1)],
                fill=(*ring_rgb, ta),
                width=tlw,
            )

        # Crisp bright white center spark on initial frames
        if p < 0.21:
            cf = (1.0 - p / 0.21) ** 1.55
            cr = sz * 0.026 * scale_k * cf + 2.5
            ca_core = clamp_u8(cf * 255.0)
            d.ellipse([cx - cr, cy - cr, cx + cr, cy + cr], fill=(255, 255, 255, ca_core))

    return frame.resize((cell_size, cell_size), Image.LANCZOS)


def make_note_hit_sheet(
    cols: int,
    rows: int,
    cell: int,
    active_frames: int,
    ring_rgb=(232, 245, 255),
    glow_rgb=(100, 188, 255),
    double_ring: bool = False,
    r_min_frac: float = 0.095,
    r_max_frac: float = 0.295,
) -> Image.Image:
    sheet = Image.new("RGBA", (cols * cell, rows * cell), (0, 0, 0, 0))
    denom = max(1, active_frames - 1)
    for idx in range(active_frames):
        r = idx // cols
        c = idx % cols
        p = idx / denom
        fr = render_minimal_hit_frame(
            cell, p, ring_rgb=ring_rgb, glow_rgb=glow_rgb,
            double_ring=double_ring, r_min_frac=r_min_frac, r_max_frac=r_max_frac,
        )
        sheet.paste(fr, (c * cell, r * cell))
    return sheet


def make_touch_effect_sheet() -> Image.Image:
    """512x512 (4x4, 14 active frames) balanced minimalist white-cyan touch ripple."""
    cols, rows, cell, active = 4, 4, 128, 14
    sheet = Image.new("RGBA", (cols * cell, rows * cell), (0, 0, 0, 0))
    S = 2
    sz = cell * S
    cx = cy = sz * 0.5
    for idx in range(active):
        p = idx / max(1, active - 1)
        ease = 1.0 - (1.0 - p) ** 2.2
        fade = (1.0 - p) ** 1.22
        R = lerp(sz * 0.13, sz * 0.35, ease)
        fr = Image.new("RGBA", (sz, sz), (0, 0, 0, 0))
        d = ImageDraw.Draw(fr)
        a = clamp_u8(fade * 235.0)
        if a > 2:
            d.ellipse([cx - R, cy - R, cx + R, cy + R], outline=(235, 250, 255, a), width=4)
        sheet.paste(fr.resize((cell, cell), Image.LANCZOS), ((idx % cols) * cell, (idx // cols) * cell))
    return sheet


def make_challenge_ring_sheet() -> Image.Image:
    """1080x1080 (4x4, 16 frames of 270x270) fuller official-scale bright white-cyan hold/challenge ring."""
    return make_note_hit_sheet(
        cols=4,
        rows=4,
        cell=270,
        active_frames=16,
        ring_rgb=(255, 255, 255),
        glow_rgb=(140, 238, 255),
        double_ring=False,
        r_min_frac=0.120,
        r_max_frac=0.355,
    )


def make_minimal_arc_plist(r0: float, g0: float, b0: float, r1: float, g1: float, b1: float) -> str:
    """Minimalist ice-blue Arc hold sparkle plist at OFFICIAL Arcaea particle size (simplified geometry, full visibility)."""
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0">
<dict>
\t<key>angle</key>
\t<real>-52</real>
\t<key>angleVariance</key>
\t<real>19</real>
\t<key>blendFuncDestination</key>
\t<integer>1</integer>
\t<key>blendFuncSource</key>
\t<integer>770</integer>
\t<key>duration</key>
\t<real>-1</real>
\t<key>emitterType</key>
\t<real>1</real>
\t<key>finishColorAlpha</key>
\t<real>0.0</real>
\t<key>finishColorBlue</key>
\t<real>{b1:.2f}</real>
\t<key>finishColorGreen</key>
\t<real>{g1:.2f}</real>
\t<key>finishColorRed</key>
\t<real>{r1:.2f}</real>
\t<key>finishColorVarianceAlpha</key>
\t<real>0</real>
\t<key>finishColorVarianceBlue</key>
\t<real>0</real>
\t<key>finishColorVarianceGreen</key>
\t<real>0</real>
\t<key>finishColorVarianceRed</key>
\t<real>0</real>
\t<key>finishParticleSize</key>
\t<real>52</real>
\t<key>finishParticleSizeVariance</key>
\t<real>8</real>
\t<key>gravityx</key>
\t<real>0</real>
\t<key>gravityy</key>
\t<real>0</real>
\t<key>maxParticles</key>
\t<real>10</real>
\t<key>maxRadius</key>
\t<real>0</real>
\t<key>maxRadiusVariance</key>
\t<real>0</real>
\t<key>minRadius</key>
\t<real>26</real>
\t<key>particleLifespan</key>
\t<real>0.42</real>
\t<key>particleLifespanVariance</key>
\t<real>0.05</real>
\t<key>radialAccelVariance</key>
\t<real>0</real>
\t<key>radialAcceleration</key>
\t<real>0</real>
\t<key>rotatePerSecond</key>
\t<real>-36</real>
\t<key>rotatePerSecondVariance</key>
\t<real>180</real>
\t<key>rotationEnd</key>
\t<real>720</real>
\t<key>rotationEndVariance</key>
\t<real>0</real>
\t<key>rotationStart</key>
\t<real>0</real>
\t<key>rotationStartVariance</key>
\t<real>90</real>
\t<key>sourcePositionVariancex</key>
\t<real>16</real>
\t<key>sourcePositionVariancey</key>
\t<real>18</real>
\t<key>sourcePositionx</key>
\t<real>320</real>
\t<key>sourcePositiony</key>
\t<real>480</real>
\t<key>speed</key>
\t<real>0</real>
\t<key>speedVariance</key>
\t<real>0</real>
\t<key>startColorAlpha</key>
\t<real>0.95</real>
\t<key>startColorBlue</key>
\t<real>{b0:.2f}</real>
\t<key>startColorGreen</key>
\t<real>{g0:.2f}</real>
\t<key>startColorRed</key>
\t<real>{r0:.2f}</real>
\t<key>startColorVarianceAlpha</key>
\t<real>0.05</real>
\t<key>startColorVarianceBlue</key>
\t<real>0.04</real>
\t<key>startColorVarianceGreen</key>
\t<real>0.04</real>
\t<key>startColorVarianceRed</key>
\t<real>0.04</real>
\t<key>startParticleSize</key>
\t<real>175</real>
\t<key>startParticleSizeVariance</key>
\t<real>24</real>
\t<key>tangentialAccelVariance</key>
\t<real>0</real>
\t<key>tangentialAcceleration</key>
\t<real>0</real>
\t<key>textureFileName</key>
\t<string>particle_arc.png</string>
\t<key>textureImageData</key>
\t<string></string>
</dict>
</plist>
"""


def make_particle_arc() -> Image.Image:
    """64x64 full-frame clean minimalist starlight flare (matches official particle_arc coverage)."""
    W = H = 64
    im = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    px = im.load()
    c = (W - 1) * 0.5
    for y in range(H):
        for x in range(W):
            dx = (x - c) / c
            dy = (y - c) / c
            r = math.hypot(dx, dy)
            # Full-frame clean luminous core + crisp minimalist 4-point cross flare (no noise/clutter)
            core = max(0.0, 1.0 - r / 0.88) ** 2.1
            inner_hot = max(0.0, 1.0 - r / 0.36) ** 1.6
            star_h = math.exp(-abs(dy) * 9.5) * max(0.0, 1.0 - abs(dx) * 0.98)
            star_v = math.exp(-abs(dx) * 9.5) * max(0.0, 1.0 - abs(dy) * 0.98)
            val = min(1.0, core * 0.72 + inner_hot * 0.65 + (star_h + star_v) * 0.78)
            px[x, y] = (255, 255, 255, clamp_u8(val * 255.0))
    return im


# ---------------------------------------------------------------------------
# 16. Optional Web-Simulator Deep Space Backdrop (1920x1440 4:3 JPEG + 4x4 clear)
#     Arcaea's img/bg/1080/*.jpg are natively 1920x1440 (4:3) so tablets show
#     full-bleed sky without top/bottom black bars while 16:9 devices crop cleanly.
# ---------------------------------------------------------------------------
def make_space_bg() -> Image.Image:
    W, H = 1920, 1440
    # Render gradient at 480x360 then smoothly upscale for speed & silky smoothness
    sw, sh = 480, 360
    small = Image.new("RGB", (sw, sh), (4, 9, 22))
    spx = small.load()

    for y in range(sh):
        ty = y / (sh - 1)
        for x in range(sw):
            tx = (x / (sw - 1)) - 0.5  # -0.5 .. 0.5
            # Deep radial horizon nebula centered around y=0.44 (matches 4:3 & 16:9 horizon)
            dx = tx * 1.15
            dy = (ty - 0.44) * 1.25
            dist = math.hypot(dx, dy)
            neb = max(0.0, 1.0 - dist / 1.05) ** 1.85

            # Subtle upper-sky midnight-navy tint so top of 4:3 screen is deep blue, not flat black
            top_glow = max(0.0, 1.0 - ty / 0.55) ** 1.4
            # Subtle lower dark-blue wash
            low = max(0.0, (ty - 0.45) / 0.55) ** 1.4

            r = 4 + neb * 15 + top_glow * 4 + low * 4
            g = 9 + neb * 31 + top_glow * 9 + low * 10
            b = 22 + neb * 68 + top_glow * 24 + low * 24
            spx[x, y] = (clamp_u8(r), clamp_u8(g), clamp_u8(b))

    im = small.resize((W, H), Image.BICUBIC)
    d = ImageDraw.Draw(im)

    # Crisp subtle deterministic starfield across full 4:3 sky
    rng = random.Random(4207)
    for _ in range(260):
        sx = rng.randint(10, W - 11)
        sy = rng.randint(10, int(H * 0.84))
        bright = rng.uniform(0.28, 0.88)
        rad = 1 if bright < 0.65 else 2
        col = (
            clamp_u8(150 * bright + 42),
            clamp_u8(195 * bright + 48),
            clamp_u8(255 * bright),
        )
        if rad == 1:
            d.point((sx, sy), fill=col)
        else:
            d.ellipse([sx - 1, sy - 1, sx + 1, sy + 1], fill=col)

    # Very faint geometric horizon line mist at y ~ 0.40 * H
    ov = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    od = ImageDraw.Draw(ov)
    hy = int(H * 0.40)
    od.line([(0, hy), (W, hy)], fill=(120, 190, 255, 32), width=2)
    ov = ov.filter(ImageFilter.GaussianBlur(radius=3))
    im = Image.alpha_composite(im.convert("RGBA"), ov).convert("RGB")
    return im


def save_png(im: Image.Image, path: str):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    im.save(path, format="PNG", optimize=True)


def generate_all(out_root: str):
    """
    Writes skin assets organized by category under out_root:
      notes/    -> img/note*.png, models/tap_*.png
      track/    -> img/track*.png, img/lane_hit.png, img/*skylabel.png, img/bg_glow_*.png
      effects/  -> img/arc_*.png, img/1080/arc_cap.png, img/height_indicator.png,
                   img/hit_*.png, particle/particle_arc.png
      bg/       -> bg_space.jpg, bg_clear_empty.png
    """
    print(f"Generating ArcSkin textures into: {out_root}")

    # --- 1. Notes ---
    note_light = make_tap_note(dark_variant=False)
    note_dark = make_tap_note(dark_variant=True)
    save_png(note_light, os.path.join(out_root, "notes/img/note.png"))
    save_png(note_dark, os.path.join(out_root, "notes/img/note_dark.png"))

    hold_l = make_hold_note(highlight=False, dark_variant=False)
    hold_l_hi = make_hold_note(highlight=True, dark_variant=False)
    hold_d = make_hold_note(highlight=False, dark_variant=True)
    hold_d_hi = make_hold_note(highlight=True, dark_variant=True)
    save_png(hold_l, os.path.join(out_root, "notes/img/note_hold.png"))
    save_png(hold_l_hi, os.path.join(out_root, "notes/img/note_hold_hi.png"))
    save_png(hold_d, os.path.join(out_root, "notes/img/note_hold_dark.png"))
    save_png(hold_d_hi, os.path.join(out_root, "notes/img/note_hold_dark_hi.png"))

    tap_l = make_arctap_tex(dark_variant=False)
    tap_d = make_arctap_tex(dark_variant=True)
    save_png(tap_l, os.path.join(out_root, "notes/models/tap_l.png"))
    save_png(tap_d, os.path.join(out_root, "notes/models/tap_d.png"))

    # --- 2. Track & Lines ---
    track_normal = make_track("normal")
    track_black = make_track("black")
    track_colorless = make_track("colorless")
    track_variants = {
        "img/track.png": track_normal,
        "img/track_dark.png": track_normal,
        "img/track_black.png": track_black,
        "img/track_colorless.png": track_colorless,
        "img/track_rei.png": track_normal,
        "img/track_finale.png": track_black,
        "img/track_tempestissimo.png": track_black,
        "img/track_arcana.png": track_normal,
        "img/track_dark_vs.png": track_normal,
        "img/track_dark_nijuusei.png": track_normal,
        "img/track_pentiment.png": track_black,
        "img/track_darklephon.png": track_normal,
    }
    for rel, tex in track_variants.items():
        save_png(tex, os.path.join(out_root, "track", rel))

    save_png(make_lane_divider(), os.path.join(out_root, "track/img/track_lane_divider.png"))
    save_png(make_extralane(False), os.path.join(out_root, "track/img/track_extralane_light.png"))
    save_png(make_extralane(True), os.path.join(out_root, "track/img/track_extralane_dark.png"))

    crit = make_critical_line(extra=False)
    crit_ex = make_critical_line(extra=True)
    for rel in (
        "img/track_critical_line.png",
        "img/track_critical_line_colorless.png",
        "img/track_critical_line_dynamix.png",
    ):
        save_png(crit, os.path.join(out_root, "track", rel))
    for rel in (
        "img/track_critical_extra_light.png",
        "img/track_critical_extra_dark.png",
    ):
        save_png(crit_ex, os.path.join(out_root, "track", rel))

    save_png(make_lane_hit(), os.path.join(out_root, "track/img/lane_hit.png"))
    save_png(make_air_input_1d(51), os.path.join(out_root, "track/img/air_input.png"))
    save_png(make_air_input_1080(), os.path.join(out_root, "track/img/1080/air_input.png"))
    save_png(make_skylabel(130, 39), os.path.join(out_root, "track/img/skylabel.png"))
    save_png(make_skylabel(165, 51), os.path.join(out_root, "track/img/1080/skylabel.png"))

    glow303 = make_bg_glow(303)
    glow394 = make_bg_glow(394)
    save_png(glow303, os.path.join(out_root, "track/img/bg_glow_light.png"))
    save_png(glow394, os.path.join(out_root, "track/img/bg_glow_dark.png"))
    save_png(glow303, os.path.join(out_root, "track/img/bg_glow_colorless.png"))
    save_png(glow303, os.path.join(out_root, "track/img/bg_glow_byd_light.png"))
    save_png(glow394, os.path.join(out_root, "track/img/bg_glow_byd_dark.png"))

    # --- 3. Arcs & Effects ---
    save_png(make_arc_body(False), os.path.join(out_root, "effects/img/arc_body.png"))
    save_png(make_arc_body(True), os.path.join(out_root, "effects/img/arc_body_hi.png"))
    save_png(make_ingame_atlas(), os.path.join(out_root, "effects/img/ingame.png"))
    save_png(make_arc_cap(256), os.path.join(out_root, "effects/img/arc_cap.png"))
    save_png(make_arc_cap(84), os.path.join(out_root, "effects/img/1080/arc_cap.png"))
    save_png(make_height_indicator(), os.path.join(out_root, "effects/img/height_indicator.png"))
    save_png(make_hit_label("pure"), os.path.join(out_root, "effects/img/hit_pure.png"))
    save_png(make_hit_label("far"), os.path.join(out_root, "effects/img/hit_far.png"))
    save_png(make_hit_label("lost"), os.path.join(out_root, "effects/img/hit_lost.png"))
    save_png(make_touch_effect_sheet(), os.path.join(out_root, "effects/img/touch_effect.png"))

    # Compact, high-contrast minimalist hit burst spritesheets (4x4 1024x1024 & 6x5 1536x1280)
    hit_ice = make_note_hit_sheet(
        cols=4, rows=4, cell=256, active_frames=16,
        ring_rgb=(255, 255, 255), glow_rgb=(140, 238, 255), double_ring=False,
    )
    hit_sapphire = make_note_hit_sheet(
        cols=4, rows=4, cell=256, active_frames=16,
        ring_rgb=(255, 255, 255), glow_rgb=(156, 224, 255), double_ring=False,
    )
    hit_sfx = make_note_hit_sheet(
        cols=6, rows=5, cell=256, active_frames=29,
        ring_rgb=(255, 255, 255), glow_rgb=(168, 248, 255), double_ring=True,
    )
    save_png(hit_ice, os.path.join(out_root, "effects/particle/note_light.png"))
    save_png(hit_ice, os.path.join(out_root, "effects/particle/note_mirai_light.png"))
    save_png(hit_ice, os.path.join(out_root, "effects/particle/note_colorless.png"))
    save_png(hit_sapphire, os.path.join(out_root, "effects/particle/note_conflict.png"))
    save_png(hit_sapphire, os.path.join(out_root, "effects/particle/note_mirai_conflict.png"))
    save_png(hit_sfx, os.path.join(out_root, "effects/particle/note_sfx.png"))
    save_png(make_challenge_ring_sheet(), os.path.join(out_root, "effects/particle/challenge_white.png"))

    save_png(make_particle_arc(), os.path.join(out_root, "effects/particle/particle_arc.png"))
    plist_ice = make_minimal_arc_plist(0.86, 0.97, 1.00, 0.56, 0.92, 1.00)
    plist_sap = make_minimal_arc_plist(0.88, 0.95, 1.00, 0.62, 0.88, 1.00)
    for rel, body in (
        ("effects/particle/particle_arc.plist", plist_ice),
        ("effects/particle/particle_arc_mirai_light.plist", plist_ice),
        ("effects/particle/particle_arc_mirai_conflict.plist", plist_sap),
    ):
        p_path = os.path.join(out_root, rel)
        os.makedirs(os.path.dirname(p_path), exist_ok=True)
        with open(p_path, "w", encoding="utf-8", newline="\n") as f:
            f.write(body)

    # --- 4. Optional Dark Space Background ---
    bg_dir = os.path.join(out_root, "bg")
    os.makedirs(bg_dir, exist_ok=True)
    bg = make_space_bg()
    bg.save(os.path.join(bg_dir, "bg_space.jpg"), format="JPEG", quality=92, optimize=True)
    # 1920x1440 transparent PNG (compresses to ~3 KB) so live GL hot-swap dimensions match 1:1
    save_png(Image.new("RGBA", (1920, 1440), (0, 0, 0, 0)), os.path.join(bg_dir, "bg_clear_empty.png"))

    count = sum(len(fns) for _, _, fns in os.walk(out_root))
    total_kb = sum(
        os.path.getsize(os.path.join(dp, fn))
        for dp, _, fns in os.walk(out_root)
        for fn in fns
    ) / 1024.0
    print(f"Done! Generated {count} files ({total_kb:.1f} KB total).")


def make_preview_sheet(pack_root: str, preview_path: str):
    W, H = 1400, 1080
    canvas = Image.new("RGBA", (W, H), (4, 8, 18, 255))
    bg = Image.open(os.path.join(pack_root, "bg/bg_space.jpg")).resize((W, H), Image.LANCZOS).convert("RGBA")
    canvas.alpha_composite(bg)
    draw = ImageDraw.Draw(canvas)

    def place(rel, x, y, max_w=None, max_h=None, scale=None):
        im = Image.open(os.path.join(pack_root, rel)).convert("RGBA")
        ow, oh = im.size
        if scale:
            im = im.resize((int(ow * scale), int(oh * scale)), Image.NEAREST)
        elif max_w or max_h:
            r = min((max_w or 9999) / ow, (max_h or 9999) / oh, 1.0)
            im = im.resize((max(1, int(ow * r)), max(1, int(oh * r))), Image.LANCZOS)
        draw.rectangle([x - 1, y - 1, x + im.width, y + im.height], outline=(70, 115, 175, 180))
        canvas.alpha_composite(im, (x, y))
        draw.text((x, y - 14), f"{rel} ({ow}x{oh})", fill=(195, 225, 255, 255))

    def place_strip(rel, x, y, w, h):
        im = Image.open(os.path.join(pack_root, rel)).convert("RGBA")
        ow, oh = im.size
        im2 = im.resize((w, h), Image.NEAREST)
        draw.rectangle([x - 1, y - 1, x + w, y + h], outline=(70, 115, 175, 180))
        canvas.alpha_composite(im2, (x, y))
        draw.text((x, y - 14), f"{rel} ({ow}x{oh})", fill=(195, 225, 255, 255))

    place("track/img/track.png", 20, 30, max_w=640, max_h=160)
    place("track/img/track_colorless.png", 700, 30, max_w=640, max_h=160)

    place("notes/img/note.png", 20, 225)
    place("notes/img/note_dark.png", 300, 225)
    place("track/img/1080/skylabel.png", 600, 232)

    place("notes/img/note_hold.png", 20, 325, max_h=240)
    place("notes/img/note_hold_hi.png", 210, 325, max_h=240)
    place("notes/models/tap_l.png", 400, 325, max_h=240)
    place("notes/models/tap_d.png", 600, 325, max_h=240)
    place("effects/img/arc_body.png", 800, 325, max_h=240)
    place("effects/img/arc_body_hi.png", 990, 325, max_h=240)
    place("effects/img/arc_cap.png", 1180, 345, max_h=190)

    place("effects/img/hit_pure.png", 20, 610)
    place("effects/img/hit_far.png", 170, 610)
    place("effects/img/hit_lost.png", 320, 610)
    place("effects/particle/particle_arc.png", 470, 610, scale=2)

    place_strip("track/img/track_critical_line.png", 20, 790, 360, 42)
    place_strip("effects/img/height_indicator.png", 420, 790, 220, 42)
    place_strip("track/img/lane_hit.png", 20, 865, 160, 185)
    place_strip("track/img/track_lane_divider.png", 220, 865, 36, 185)
    place_strip("track/img/track_extralane_light.png", 300, 865, 140, 185)
    place_strip("track/img/bg_glow_light.png", 480, 865, 140, 185)

    canvas.save(preview_path)
    print(f"Saved preview sheet: {preview_path}")


if __name__ == "__main__":
    out_dir = sys.argv[1] if len(sys.argv) > 1 else os.path.join(
        os.path.dirname(__file__), "..", "app", "src", "main", "assets", "arcskin"
    )
    out_dir = os.path.abspath(out_dir)
    generate_all(out_dir)
    if len(sys.argv) > 2:
        make_preview_sheet(out_dir, sys.argv[2])
