#!/usr/bin/env python3
"""Cut a template from a screenshot into app/src/main/assets/templates using the ok-script naming
`<name>_<W>x<H>_<x>_<y>.png` (W x H = screenshot size). Removes other files with the same feature name.

  tools/cut_template.py shot.png mhud_jump 2735 935 120 135
  tools/cut_template.py shot.png --list              # list templates cut from a WxH reference
"""

import glob
import os
import re
import sys

import cv2

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TPL = os.path.join(ROOT, "app", "src", "main", "assets", "templates")
RX = re.compile(r"^(.+)_(\d+)x(\d+)_(\d+)_(\d+)\.png$")


def cut(shot, name, x, y, w, h):
    img = cv2.imread(shot)
    if img is None:
        raise SystemExit(f"cannot read {shot}")
    H, W = img.shape[:2]
    if x < 0 or y < 0 or x + w > W or y + h > H:
        raise SystemExit("box outside screenshot")
    for p in glob.glob(os.path.join(TPL, "*.png")):
        m = RX.match(os.path.basename(p))
        if m and m.group(1) == name:
            os.remove(p)
            print("removed", os.path.basename(p))
    out = os.path.join(TPL, f"{name}_{W}x{H}_{x}_{y}.png")
    cv2.imwrite(out, img[y : y + h, x : x + w])
    print("wrote", os.path.basename(out))


if __name__ == "__main__":
    a = sys.argv[1:]
    if len(a) == 2 and a[1] == "--list":
        img = cv2.imread(a[0])
        H, W = img.shape[:2]
        for p in sorted(glob.glob(os.path.join(TPL, f"*_{W}x{H}_*.png"))):
            print(os.path.basename(p))
    elif len(a) == 6:
        cut(a[0], a[1], *map(int, a[2:]))
    else:
        print(__doc__)
