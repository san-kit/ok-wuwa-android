#!/usr/bin/env python3
"""Scores of the garden templates on the current frame: in their normal search area and anywhere on screen.

usage: garden_probe.py [shot-name]
"""

import sys
import os

sys.path.insert(0, os.path.dirname(__file__))
from ww import Engine, small  # noqa: E402

NAMES = [
    "garden_start_game",
    "garden_confirm",
    "garden_continue_game",
    "garden_new_stage",
    "garden_next_day",
    "garden_get_skip",
    "garden_get_gold",
    "garden_get_purple",
    "garden_get_confirm_gray",
    "garden_not_interested",
    "garden_not_interested_confirm",
    "garden_shop_buy",
    "garden_shop_close",
    "garden_tip_close",
    "garden_unpause",
    "a_garden_restart",
    "a_garden_back",
    "the_garden_max",
]


def best(boxes):
    if not boxes:
        return None
    b = max(boxes, key=lambda b: b.get("confidence", 0))
    return round(b.get("confidence", 0), 3), b.get("x"), b.get("y")


def main():
    e = Engine()
    f = e.frame()
    if len(sys.argv) > 1:
        small(f, sys.argv[1] + ".jpg")
    h, w = f.shape[:2]
    for n in NAMES:
        try:
            local = best(e.find(n, threshold=0.3))
            anywhere = best(e.find(n, threshold=0.3, box=[0, 0, w, h]))
        except Exception as ex:  # noqa: BLE001
            print(f"{n:32s} ERR {str(ex)[:100]}")
            continue
        if (local and local[0] >= 0.6) or (anywhere and anywhere[0] >= 0.6):
            print(f"{n:32s} area={local}  anywhere={anywhere}")


if __name__ == "__main__":
    main()
