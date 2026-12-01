# Aurora artwork

The ribbon mark was drawn for Aurora R2 from original vector paths. The editable master is [mark.svg](mark.svg). The master and export script are included under the repository's AGPL-3.0-only license. This mark does not use the HAPI robot, a stock graphic, a provider logo or an external font.

Run `python3 assets/aurora/export.py` from the repository with Pillow and FFmpeg built with its librsvg decoder. The script exports the Android adaptive foreground, themed and notification silhouettes, legacy round and square mipmaps, and web icons. The inherited resource names are kept for compatibility.
