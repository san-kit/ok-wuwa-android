# Porting guide: ok-wuthering-waves → OK-WUWA

The engine is a port of [ok-wuthering-waves](https://github.com/ok-oldking/ok-wuthering-waves) (Python, on the
ok-script framework) to Kotlin. This page explains how the two code bases line up and how to bring upstream changes
over.

Upstream baseline: 5f5d58f31bf7d23aaf177919d0eb76dcf4aa87bf (v4.0.1, 2026-12-23)

Update this line after every sync, with the upstream commit the port now matches.

## Where things are

| Module       | What it holds                                                                                               |
| ------------ | ----------------------------------------------------------------------------------------------------------- |
| `engine/`    | Plain Kotlin/JVM: the ok-script framework port and all game logic. Unit-tested on the computer.             |
| `server/`    | The root engine process: `ServerMain` (entry point), the IPC server, Android adapters for `engine`.         |
| `rootsys/`   | Root-only Android internals: screen capture through a virtual display, input injection (scrcpy techniques). |
| `app/`       | The Android app: Compose UI, floating panel, schedules, notifications, engine launcher.                     |
| `devtools/`  | Desktop harness that runs `engine` against screenshots or a live phone over adb.                            |
| `enginedev/` | Development-only APK that carries the engine, for `tools/dev_engine.sh`. Never installed as an app.         |

Inside `engine/src/main/kotlin/com/okww/engine/`:

- `task/`: the ok-script framework (`BaseTask`, `TaskExecutor`, `Config`, exceptions, scene cache).
- `core/`: `Box`, `FeatureSet` (template matching), colour ranges, image utilities, logging, `pyRound`.
- `ocr/`, `yolo/`: PaddleOCR and the Echo detector on ONNX Runtime.
- `ww/`: the game. `Labels.kt` (template names), `WWGame.kt` (global settings), `WWTasks.kt` (task list),
  `ww/task/` (tasks and `BaseWWTask*`), `ww/combat/`, `ww/chars/` (one class per character).
- `ww/MobileInteraction.kt` and `ww/hud/`: Android only. They map keyboard and mouse actions onto the touch HUD and
  read the phone HUD (party portraits, interaction icon, buttons).
- `script/`: JavaScript custom tasks (Mozilla Rhino).

Most ported files start with a `Port of src/…` comment naming their Python source.

## Conventions

- Same names in camelCase (`find_one` → `findOne`, `box_of_screen_scaled` → `boxOfScreenScaled`). Keyword arguments
  become named arguments. Keep logic, branches, timeouts, thresholds, log messages and the order of calls identical.
- Tuples become small data classes (`TeamState(inTeam, current, count)`, `Stamina`, …).
- "True or None" returns become `Boolean`. Where the truthy value itself is used, keep `Any?` and test with
  `truthy()`.
- `time.time()` → `timeNow()` (epoch seconds, `Double`); `time.sleep` / `self.sleep` → `sleep(s)`.
- Python `Exception` → `IllegalStateException`. Every `except Exception` rethrows control exceptions first with
  `rethrowIfControl(e)` (`TaskDisabledException`, `FinishedException`, …).
- Python rounds half to even: use `pyRound`. Images are BGR everywhere.
- OCR: a plain string `match` is exact equality, a `Regex` is a search. `clickBox` defaults to `afterSleep = 1`,
  `waitClickFeature` to `raiseIfNotFound = true`.
- `self.tr("text")` keeps the English text: the app targets the English client.

## Phone HUD rules

PC HUD regions are remapped to the phone centrally, in the framework (template positions, `getBoxByName`,
`boxOfScreenScaled` reference boxes, skill icon boxes, the forte bar). So when porting:

- Keep every PC template name, `boxOfScreenScaled(...)` coordinate, box name, colour range and threshold exactly as in
  Python. Don't invent phone coordinates in task code.
- Keep keyboard and mouse calls as they are (`sendKey("e")`, `sendKeyDown/Up`, `mouseDown/Up`, `click()`, heavy
  attack, `"esc"` to close a menu). `MobileInteraction` maps them to touches: e/q/r/t skills, space jump, shift dodge,
  w/a/s/d joystick, m map, f interact, f2 guidebook, c resonators, 1/2/3 team slots, esc = Android Back.
- Keys without a mapping (`f1`, `z`, `4`, …), and `"esc"` sent in the open world to open the menu (Back opens the
  exit dialog there; use `openEscMenu()`), need a phone-specific path. Mark code that can't work through the remap
  with `// MOBILE-HUD: <reason>`.
- Phone-only behaviour goes behind `executor.interaction is MobileInteraction`, or is written so it does nothing at
  16:9, so the PC logic stays readable next to the Python.

## Bringing over upstream changes

1. Update the upstream checkout and list what changed since the baseline:
   `git -C ../ok-wuthering-waves log --oneline <baseline>..HEAD` and
   `git -C ../ok-wuthering-waves diff --stat <baseline>..HEAD -- src config.py assets`.
2. For every changed Python file, find its Kotlin port (the `Port of src/…` comment, the class name, a log message or
   a template name) and apply the same change with the conventions above.
3. New or changed templates: upstream ships them cut out in `assets/templates/` (`<name>_<W>x<H>_<x>_<y>.png`).
   Copy them unchanged into `app/src/main/assets/templates/` (remove the old file when a name's size or position
   changed) and add new names to `Labels.kt`. A new Echo model replaces `app/src/main/assets/models/echo.onnx`.
4. New characters: a class in `ww/chars/`, a row in `CharFactory`, and an entry in the character registry.
5. New settings: the task's `defaultConfig`, `configDescription` and `configType`, or the group in `WWGame.kt`.
   The app renders options from those, so no UI work is needed.
6. Leave the Android-only parts alone (`MobileInteraction`, `ww/hud/`, `server/`, `rootsys/`, `app/`), unless the
   upstream change needs a new key or HUD element mapped.
7. Build and test: `./gradlew :engine:test :app:testDebugUnitTest :app:assembleRelease`.
8. Update the baseline line above and note the user-visible changes in the release notes.

## Tests and fixtures

- `engine/src/test` runs on the computer with real phone frames under `engine/src/test/resources/`.
- Fixtures must not identify anyone: black out the UID (bottom right) and the position/time watermark (bottom left)
  before adding a frame.
- `app/src/test` holds Robolectric tests, including the screenshot tests (`UiShotsTest`, `ReadmeShotsTest`) that
  render the UI from demo data.

## Testing on a phone

`tools/dev_engine.sh` builds `enginedev`, pushes it and starts a separate development engine (port 47392, data in
`/data/local/tmp/okww_dev`), next to the app's own engine. `tools/ww.py` and `tools/engine_client.py` talk to it over
`adb forward`; `docs/ipc.md` lists the commands. Trigger tasks act on the live game as soon as they are enabled, and
tasks can spend in-game resources: test on an account and at a time where that's fine.
