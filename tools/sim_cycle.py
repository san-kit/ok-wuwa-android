#!/usr/bin/env python3
"""Dev helper: run AutoCombat in the Simulation Challenge (High Noon Training Ground) WITHOUT claiming rewards.

  sim_cycle.py [--max SECONDS] [--frames PREFIX] [--no-leave]

Leaves the current realm if needed (exit icon + Confirm), enters the challenge from the Guidebook, starts it with the
interaction entry, enables AutoCombatTask until "Claim the rewards" shows (or --max), disables it and leaves again.
Entering and leaving costs nothing: Waveplates are only spent on claiming, which this script never does.
"""

import argparse
import sys
import time

sys.path.insert(0, __file__.rsplit("/", 1)[0])
from ww import Engine, ocr_texts, save  # noqa: E402


def texts(e):
    return [t[0] for t in ocr_texts(e.ocr())]


def tap_text(e, label):
    for t in ocr_texts(e.ocr()):
        if t[0] == label:
            x, y, w, h = t[2], t[3], t[4], t[5]
            e.tap((x + w / 2) / 0.75, (y + h / 2) / 0.75)
            return True
    return False


def wait_hud(e, timeout=40):
    end = time.time() + timeout
    while time.time() < end:
        time.sleep(2)
        if e.call("debug.eval", name="hud")["visible"]:
            return True
    return False


def leave_realm(e):
    if not e.call("debug.eval", name="combat")["realm"]:
        return False
    e.tap(168, 85)
    time.sleep(2)
    if tap_text(e, "Confirm"):
        wait_hud(e)
        time.sleep(1)
        return True
    return False


def enter(e):
    e.tap(2386, 84)
    time.sleep(2.5)  # Guidebook
    e.tap(195, 427)
    time.sleep(2)  # Material Collection tab
    e.tap(667, 413)
    time.sleep(2.5)  # Simulation row
    e.tap(2853, 475)
    time.sleep(3)  # High Noon Training Ground
    if "Solo Challenge" not in texts(e):
        return False
    e.tap(2792, 1299)
    time.sleep(3)
    if "Start Challenge" not in texts(e):
        return False
    e.tap(2720, 1312)
    return wait_hud(e)


def learn_icons(e):
    """Brings every member on the field once (out of combat) so the engine learns their idle attack icons."""
    for _ in range(5):
        e.call("debug.eval", name="team")
        time.sleep(0.15)
    learned = set()
    for _ in range(2):
        r = e.call("debug.eval", name="team")
        for target in [m.strip() for m in r["members"].strip("[]").split(",")]:
            if target == "unknown":
                continue
            r = e.call("debug.eval", name="team")
            mem = [m.strip() for m in r["members"].strip("[]").split(",")]
            cur = int(r["st"].split("/")[1])
            if target in mem and mem.index(target) != cur:
                e.call("debug.eval", name="act", key=str(mem.index(target) + 1))
                time.sleep(2.0)
            for _ in range(8):
                a = e.call("debug.eval", name="action")
                time.sleep(0.25)
            if a["idle"]:
                learned.add(a["current"])
    print("idle icons:", sorted(learned))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--max", type=float, default=180)
    ap.add_argument("--frames", default=None)
    ap.add_argument("--no-leave", action="store_true")
    ap.add_argument("--learn", action="store_true", help="learn the idle attack icons first")
    a = ap.parse_args()
    e = Engine()
    for t in (
        "AutoCombatTask",
        "AutoPickTask",
        "AutoLoginTask",
        "AutoDialogTask",
        "FastTravelTask",
    ):
        e.call("setTriggerEnabled", task=t, enabled=False)
    leave_realm(e)
    if not enter(e):
        print("could not enter the challenge")
        return 1
    for _ in range(4):
        e.call("debug.eval", name="team")
        time.sleep(0.2)
    if a.learn:
        learn_icons(e)
    e.call("debug.eval", name="act", key="f")  # start the challenge
    time.sleep(1.5)
    t0 = time.time()
    e.call("setTriggerEnabled", task="AutoCombatTask", enabled=True)
    done, i = None, 0
    while time.time() - t0 < a.max:
        time.sleep(3)
        if a.frames:
            save(e.frame(), f"{a.frames}_{i:02d}.png")
            i += 1
        if any("Claim the rewards" in s or "Challenge Complete" in s for s in texts(e)):
            done = time.time() - t0
            break
    e.call("setTriggerEnabled", task="AutoCombatTask", enabled=False)
    print(
        "completed after %.0f s" % done
        if done
        else "NOT completed within %.0f s" % a.max
    )
    if not a.no_leave:
        time.sleep(2)
        leave_realm(e)
    return 0


if __name__ == "__main__":
    sys.exit(main())
