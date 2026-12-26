#!/usr/bin/env python3
"""Cherry 런처 아이콘(레거시 PNG) 생성기.

깊은 버건디 라운드 스퀘어(#7A2439 -> #4E1321) + 깔끔한 화이트/크림 체리 한 쌍 + 샴페인 골드 잎 포인트.
mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png, ic_launcher_round.png 를 만든다.
(사용자가 네모형을 선호하므로 두 파일 모두 깔끔한 네모형 라운드 스퀘어로 통일한다.)
"""
from pathlib import Path
from math import cos, sin, pi

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"

BURGUNDY_TOP = (128, 34, 58)     # #80223A
BURGUNDY_BOTTOM = (72, 16, 30)   # #48101E
CREAM = (255, 250, 248, 255)
CREAM_SHADE = (232, 210, 214, 255)
CHERRY_RED = (214, 46, 82, 255)  # 생기 있는 루비 체리 하이라이트용
BRASS = (212, 174, 114, 255)     # #D4AE72 (따뜻한 샴페인 골드)
BRASS_DARK = (176, 138, 82, 255)
WHITE_GLOW = (255, 232, 236, 255)

SIZES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

MASTER = 512
SUPERSAMPLE = 4
S = MASTER * SUPERSAMPLE


def v(x):
    return x * SUPERSAMPLE


def bezier(p0, p1, p2, p3, steps=48):
    pts = []
    for i in range(steps + 1):
        t = i / steps
        mt = 1 - t
        x = mt**3 * p0[0] + 3 * mt**2 * t * p1[0] + 3 * mt * t**2 * p2[0] + t**3 * p3[0]
        y = mt**3 * p0[1] + 3 * mt**2 * t * p1[1] + 3 * mt * t**2 * p2[1] + t**3 * p3[1]
        pts.append((v(x), v(y)))
    return pts


def draw_thick_curve(draw, pts, width, color):
    w = v(width)
    draw.line(pts, fill=color, width=w, joint="curve")
    r = w / 2
    for x, y in (pts[0], pts[-1]):
        draw.ellipse([x - r, y - r, x + r, y + r], fill=color)


def make_background() -> Image.Image:
    """벨벳 버건디 세로 그라데이션 + 은은한 상단 광택."""
    grad = Image.new("RGB", (1, MASTER))
    for y in range(MASTER):
        t = (y / (MASTER - 1)) ** 0.92
        c = tuple(
            round(BURGUNDY_TOP[i] * (1 - t) + BURGUNDY_BOTTOM[i] * t)
            for i in range(3)
        )
        grad.putpixel((0, y), c)
    bg = grad.resize((MASTER, MASTER), Image.BILINEAR).convert("RGBA")

    glow = Image.new("L", (MASTER, MASTER), 0)
    gd = ImageDraw.Draw(glow)
    gd.ellipse([-120, -180, 340, 260], fill=55)
    glow = glow.filter(ImageFilter.GaussianBlur(34))
    light = Image.new("RGBA", (MASTER, MASTER), (255, 224, 232, 255))
    bg = Image.composite(light, bg, glow.point(lambda p: p // 3))
    return bg


def make_icon() -> Image.Image:
    """512x512 RGBA 네모형(스쿼클 라운드 스퀘어) 체리 아이콘."""
    bg = make_background().resize((S, S), Image.LANCZOS)

    # 아주 은은한 드롭 섀도우 레이어
    shadow_layer = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow_layer)

    # 두 체리 좌표 (좌하단 / 우하단 — 균형 잡힌 쌍둥이 실루엣)
    c1 = (192, 344)
    r1 = 74
    c2 = (328, 326)
    r2 = 68

    sd.ellipse([v(c1[0] - r1), v(c1[1] - r1 + 10), v(c1[0] + r1), v(c1[1] + r1 + 10)], fill=(30, 4, 12, 95))
    sd.ellipse([v(c2[0] - r2), v(c2[1] - r2 + 10), v(c2[0] + r2), v(c2[1] + r2 + 10)], fill=(30, 4, 12, 95))
    shadow_layer = shadow_layer.filter(ImageFilter.GaussianBlur(v(14)))
    bg = Image.alpha_composite(bg, shadow_layer)

    draw = ImageDraw.Draw(bg)

    # 줄기 두 갈래 (샴페인 골드)
    stem1 = bezier((294, 98), (242, 148), (206, 212), (196, 276))
    stem2 = bezier((294, 98), (288, 162), (308, 214), (324, 262))
    draw_thick_curve(draw, stem1, 16, BRASS)
    draw_thick_curve(draw, stem2, 16, BRASS)

    # 오른쪽 작은 잎 (샴페인 골드)
    leaf_pts = []
    # 부드러운 잎 윤곽
    leaf_top = bezier((296, 102), (344, 72), (394, 88), (402, 114), steps=28)
    leaf_bot = bezier((402, 114), (374, 148), (326, 144), (296, 102), steps=28)
    leaf_pts = leaf_top + leaf_bot
    draw.polygon(leaf_pts, fill=BRASS)
    # 잎맥
    vein = bezier((304, 105), (340, 108), (368, 110), (392, 112), steps=16)
    draw_thick_curve(draw, vein, 4, BURGUNDY_TOP + (150,))

    # 줄기 꼭지 캡
    draw.ellipse([v(284), v(88), v(304), v(108)], fill=BRASS_DARK)

    # 체리 2 (뒤쪽 오른쪽 체리)
    draw.ellipse([v(c2[0] - r2), v(c2[1] - r2), v(c2[0] + r2), v(c2[1] + r2)], fill=CREAM)
    # 뒤 체리 왼쪽 하이라이트/광택
    draw.arc([v(c2[0] - r2 + 16), v(c2[1] - r2 + 14), v(c2[0] + r2 - 16), v(c2[1] + r2 - 14)],
             start=200, end=258, fill=BURGUNDY_TOP + (70,), width=v(7))

    # 체리 1 (앞쪽 왼쪽 체리 — 뒤 체리와 경계가 살짝 보이도록 버건디 림!)
    rim = 7
    draw.ellipse(
        [v(c1[0] - r1 - rim), v(c1[1] - r1 - rim), v(c1[0] + r1 + rim), v(c1[1] + r1 + rim)],
        fill=(94, 22, 40, 255),
    )
    draw.ellipse([v(c1[0] - r1), v(c1[1] - r1), v(c1[0] + r1), v(c1[1] + r1)], fill=CREAM)

    # 왼쪽 위 귀여운 반짝임 하이라이트 (두 체리)
    for (cx, cy, rr) in [(c1[0], c1[1], r1), (c2[0], c2[1], r2)]:
        hx, hy = cx - rr * 0.34, cy - rr * 0.34
        draw.ellipse([v(hx - 13), v(hy - 9), v(hx + 13), v(hy + 9)], fill=CHERRY_RED)
        # 작은 광택 점
        dx, dy = cx - rr * 0.12, cy - rr * 0.50
        draw.ellipse([v(dx - 5), v(dy - 5), v(dx + 5), v(dy + 5)], fill=BRASS)

    # 얇고 고급스러운 안쪽 골드 테두리(미세 포인트)
    inner_margin = 16
    draw.rounded_rectangle(
        [v(inner_margin), v(inner_margin), v(MASTER - inner_margin), v(MASTER - inner_margin)],
        radius=v(84),
        outline=(212, 174, 114, 48),
        width=v(2),
    )

    # 깔끔한 네모형(라운드 스퀘어) 마스크
    mask = Image.new("L", (S, S), 0)
    md = ImageDraw.Draw(mask)
    md.rounded_rectangle([0, 0, S - 1, S - 1], radius=v(96), fill=255)

    icon = Image.new("RGBA", (S, S), (0, 0, 0, 0))
    icon.paste(bg, (0, 0), mask)
    return icon.resize((MASTER, MASTER), Image.LANCZOS)


def main() -> None:
    square = make_icon()

    preview_dir = ROOT / "tools"
    square.save(preview_dir / "icon-preview-square.png")
    # 레거시 round 파일도 깔끔한 네모형으로 통일
    square.save(preview_dir / "icon-preview-round.png")

    for density, px in SIZES.items():
        folder = RES / f"mipmap-{density}"
        folder.mkdir(parents=True, exist_ok=True)
        resized = square.resize((px, px), Image.LANCZOS)
        resized.save(folder / "ic_launcher.png", optimize=True)
        resized.save(folder / "ic_launcher_round.png", optimize=True)
        print(f"{density}: {px}x{px} -> {folder}")


if __name__ == "__main__":
    main()
