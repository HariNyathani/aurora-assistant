#!/usr/bin/env python3
"""Export the editable SVG master to Android and web using FFmpeg and Pillow."""
from io import BytesIO
from pathlib import Path
from subprocess import check_output
from tempfile import TemporaryDirectory
from xml.etree import ElementTree as ET

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
MASTER = Path(__file__).with_name("mark.svg")
master = ET.parse(MASTER).getroot()
paths = [(item.attrib["fill"], item.attrib["d"]) for item in master if item.tag.endswith("path")]
background = master[0].attrib["fill"]
android = ROOT / "android/app/src/main/res"
drawables = android / "drawable"

def tile_svg(radius: int, mono: bool = False, padding: bool = False) -> str:
    tile = "" if mono else f'<rect width="128" height="128" rx="{radius}" fill="{background}"/>'
    mark = "".join(f'<path fill="{("#000000" if mono else color)}" d="{path}"/>' for color, path in paths)
    if padding:
        mark = f'<g transform="translate(14 14) scale(.78125)">{mark}</g>'
    return f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128" width="512" height="512">{tile}{mark}</svg>\n'

def vector(size: int, mono: bool) -> str:
    xml = "".join(
        f'    <path android:fillColor="{("#FFFFFF" if mono else color)}" android:pathData="{path}" />\n'
        for color, path in paths
    )
    scale = 0.66 if size == 108 else 1
    offset = 64 * (1 - scale)
    return (
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<!-- Generated from assets/aurora/mark.svg. -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    android:width="{size}dp" android:height="{size}dp"\n'
        '    android:viewportWidth="128" android:viewportHeight="128">\n'
        f'    <group android:scaleX="{scale}" android:scaleY="{scale}" '
        f'android:translateX="{offset:.2f}" android:translateY="{offset:.2f}">\n'
        + "".join("    " + line for line in xml.splitlines(keepends=True))
        + '    </group>\n</vector>\n'
    )

def raster(svg: str, directory: Path) -> Image.Image:
    image = directory / "mark.svg"
    image.write_text(svg)
    png = check_output([
        "ffmpeg", "-hide_banner", "-loglevel", "error", "-threads", "1", "-i", str(image),
        "-frames:v", "1", "-threads", "1", "-c:v", "png", "-f", "image2pipe", "-",
    ])
    return Image.open(BytesIO(png)).convert("RGBA")

def main() -> None:
    for filename, dp, mono in (
        ("ic_launcher_foreground.xml", 108, False),
        ("ic_launcher_monochrome.xml", 108, True),
        ("ic_stat_hapi.xml", 24, True),
    ):
        (drawables / filename).write_text(vector(dp, mono))
    (android / "values/aurora_brand.xml").write_text(
        f'<resources><color name="aurora_launcher_background">{background}</color></resources>\n'
    )
    for spec in android.glob("mipmap-anydpi*/ic_launcher*.xml"):
        spec.write_text(spec.read_text().replace("@color/hapi_warm_white", "@color/aurora_launcher_background"))

    with TemporaryDirectory() as tmp:
        directory = Path(tmp)
        normal = raster(tile_svg(26), directory)
        circle = raster(tile_svg(64), directory)
        masked = raster(tile_svg(0, padding=True), directory)
        for density, side in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
            out = android / f"mipmap-{density}"
            normal.resize((side, side), Image.Resampling.LANCZOS).save(out / "ic_launcher.png")
            circle.resize((side, side), Image.Resampling.LANCZOS).save(out / "ic_launcher_round.png")
        for public in (ROOT / "web/public", ROOT / "website/public", ROOT / "docs/public"):
            public.mkdir(exist_ok=True)
            (public / ("logo.svg" if public.parent.name == "docs" else "icon.svg")).write_text(tile_svg(26))
            normal.save(public / "favicon.ico", sizes=[(16, 16), (32, 32), (48, 48)])
            if public.parent.name != "docs":
                normal.resize((180, 180), Image.Resampling.LANCZOS).save(public / "apple-touch-icon-180x180.png")
        public = ROOT / "web/public"
        (public / "mask-icon.svg").write_text(tile_svg(0, mono=True))
        for target in public.glob("pwa-*.png"):
            side = int(target.stem.rsplit("-", 1)[-1].split("x")[0])
            source = masked if "maskable" in target.name else normal
            source.resize((side, side), Image.Resampling.LANCZOS).save(target)

if __name__ == "__main__":
    main()
