#!/usr/bin/env python3
"""Cherry v1.3 런처 아이콘 생성기 — 최종 승인 로고(downloads/cherry-icon-approved.png).

딥 체리-레드 배경 + 크림 화이트 말풍선 + 미니멀 쌍체리 실루엣을 기준으로
  · mipmap-{mdpi,hdpi,xhdpi,xxhdpi,xxxhdpi}/ic_launcher.png, ic_launcher_round.png
  · res/drawable-nodpi/cherry_icon_full.png  (적응형 아이콘 전경 — 108dp 캔버스 안전영역에 맞게 축소)
  · tools/icon-preview-square.png, tools/icon-preview-round.png (512px 미리보기)
를 만든다. (레거시 ic_launcher_round 도 사용자 선호에 맞춰 네모형 라운드 스퀘어로 통일)
"""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFilter

ROOT = Path(__file__).resolve().parent.parent
RES = ROOT / "app" / "src" / "main" / "res"
TOOLS = ROOT / "tools"
SOURCE = TOOLS / "cherry-icon-approved.png"

SIZES = {
    "mdpi": 48,
    "hdpi": 72,
    "xhdpi": 96,
    "xxhdpi": 144,
    "xxxhdpi": 192,
}

PREVIEW = 512
ADAPTIVE = 432          # 108dp x 4 (xxxhdpi 기준 전경 레이어 픽셀)
ADAPTIVE_INNER = 288    # 108dp 중 보이는 72dp 영역 = 288px → 말풍선이 원형 마스크 안에 들어오도록 축소


def rounded_mask(size: int, radius_ratio: float) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).rounded_rectangle([0, 0, size - 1, size - 1], radius=int(size * radius_ratio), fill=255)
    return m


def circle_mask(size: int) -> Image.Image:
    m = Image.new("L", (size, size), 0)
    ImageDraw.Draw(m).ellipse([0, 0, size - 1, size - 1], fill=255)
    return m


def make_square(src: Image.Image, size: int) -> Image.Image:
    """승인 로고를 라운드 스퀘어(반경 ~20%)로 잘라 size x size RGBA 로 만든다."""
    base = src.convert("RGBA").resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(base, (0, 0), rounded_mask(size, 0.20))
    return out


def make_round(src: Image.Image, size: int) -> Image.Image:
    base = src.convert("RGBA").resize((size, size), Image.LANCZOS)
    out = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    out.paste(base, (0, 0), circle_mask(size))
    return out


def make_adaptive_foreground(src: Image.Image) -> Image.Image:
    """적응형 아이콘 전경(432x432): 승인 로고를 288px 로 줄여 중앙에 두고,
    바깥은 같은 배경을 흐리게 확장해 이음새 없이 채운다. 원형/스쿼클 마스크에서도 말풍선이 잘리지 않는다."""
    full = src.convert("RGBA").resize((ADAPTIVE, ADAPTIVE), Image.LANCZOS)
    bg = full.filter(ImageFilter.GaussianBlur(36))
    inner = src.convert("RGBA").resize((ADAPTIVE_INNER, ADAPTIVE_INNER), Image.LANCZOS)
    soft = rounded_mask(ADAPTIVE_INNER, 0.14).filter(ImageFilter.GaussianBlur(6))
    off = (ADAPTIVE - ADAPTIVE_INNER) // 2
    bg.paste(inner, (off, off), soft)
    return bg


def main() -> None:
    if not SOURCE.exists():
        raise SystemExit(f"승인 로고 파일이 없어요: {SOURCE}")
    src = Image.open(SOURCE)

    square = make_square(src, PREVIEW)
    rnd = make_round(src, PREVIEW)
    square.save(TOOLS / "icon-preview-square.png")
    rnd.save(TOOLS / "icon-preview-round.png")

    for density, px in SIZES.items():
        folder = RES / f"mipmap-{density}"
        folder.mkdir(parents=True, exist_ok=True)
        sq = make_square(src, px)
        sq.save(folder / "ic_launcher.png", optimize=True)
        # 레거시 round 파일도 네모형으로 통일 (v1.2 정책 유지)
        sq.save(folder / "ic_launcher_round.png", optimize=True)
        print(f"{density}: {px}x{px} -> {folder}")

    fg = make_adaptive_foreground(src)
    nodpi = RES / "drawable-nodpi"
    nodpi.mkdir(parents=True, exist_ok=True)
    fg.save(nodpi / "cherry_icon_full.png", optimize=True)
    print(f"adaptive foreground: {ADAPTIVE}x{ADAPTIVE} -> {nodpi / 'cherry_icon_full.png'}")


if __name__ == "__main__":
    main()
