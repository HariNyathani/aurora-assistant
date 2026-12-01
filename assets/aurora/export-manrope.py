#!/usr/bin/env python3
"""Generate the Android reading-face weights from a pinned Manrope variable font."""

import argparse
from hashlib import sha256
from pathlib import Path

import fontTools
from fontTools.ttLib import TTFont
from fontTools.varLib.instancer import instantiateVariableFont

SOURCE_SHA256 = "3ae11c49db0455a3cc33e37d380f20fdb8c7f8b41dc07625c177e3d87a9d6ae6"
WEIGHTS = {"regular": 400, "medium": 500, "semibold": 600, "bold": 700, "extrabold": 800}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("source", type=Path, help="Manrope[wght].ttf from the source revision in THIRD_PARTY_NOTICES.md")
    args = parser.parse_args()
    if fontTools.__version__ != "4.61.1":
        parser.error("the exporter requires fonttools==4.61.1")
    if sha256(args.source.read_bytes()).hexdigest() != SOURCE_SHA256:
        parser.error("the Manrope variable font SHA-256 does not match")

    root = Path(__file__).resolve().parents[2]
    destination = root / "android/app/src/main/res/font"
    for name, weight in WEIGHTS.items():
        with TTFont(args.source, recalcTimestamp=False) as variable:
            instance = instantiateVariableFont(variable, {"wght": weight}, updateFontNames=True)
            instance.save(destination / f"manrope_{name}.ttf")


if __name__ == "__main__":
    main()
