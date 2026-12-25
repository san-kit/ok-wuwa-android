<p align="center">
  <img src="docs/images/icon.png" width="112" alt="OK-WUWA icon">
</p>

<h1 align="center">OK-WUWA</h1>

<p align="center">
  Wuthering Waves automation for rooted Android phones.<br>
  An unofficial Android port of <a href="https://github.com/ok-oldking/ok-wuthering-waves">ok-wuthering-waves</a>, the image-recognition automation tool for PC.
</p>

<p align="center">
  <img alt="Version 4.0.02" src="https://img.shields.io/badge/version-4.0.02-1c1c1e">
  <img alt="Android 11+" src="https://img.shields.io/badge/Android-11%2B-1c1c1e">
  <img alt="Root required" src="https://img.shields.io/badge/root-required-1c1c1e">
  <img alt="arm64-v8a" src="https://img.shields.io/badge/ABI-arm64--v8a-1c1c1e">
  <img alt="License AGPL-3.0" src="https://img.shields.io/badge/license-AGPL--3.0-1c1c1e">
</p>

<p align="center">
  <a href="../../releases/latest"><b>Download the latest APK</b></a>
</p>

<p align="center">
  <img src="docs/images/home.png" width="30%" alt="Home: the running task, quick start and engine status">
  &nbsp;
  <img src="docs/images/tasks.png" width="30%" alt="Tasks: a running Daily Task with its live info and options">
  &nbsp;
  <img src="docs/images/triggers.png" width="30%" alt="Triggers: background tasks switched on and off">
</p>
<p align="center">
  <img src="docs/images/overlay.png" width="92%" alt="The floating panel over the game: running task, pause and stop, task picker">
</p>
<p align="center"><sub>Screenshots are rendered from demo data, not from a real account.</sub></p>

## What it does

OK-WUWA runs the same automation as the PC tool against the Wuthering Waves mobile client. A root process
captures the screen, recognizes the game's UI with the PC tool's templates, OCR and models, and taps for you. The app
is the control panel, and a floating panel lets you control everything without leaving the game.

The task, combat and character logic is a line-by-line port of the Python code to Kotlin, so behaviour, timings and
log messages match the PC version (v4.0.1). Keyboard and mouse actions are mapped onto the phone's touch HUD.

**One-time tasks**

- **Daily Task**: claims the monthly card and version rewards, spends Waveplates on the Tacet Suppression, Forgery
  Challenge or Simulation Challenge you choose, gets the daily Echo, claims the activity and Battle Pass rewards, and
  runs the extra tasks you pick (weekly garden, all Nightmare Nests, merge echoes, farm 4C echo).
- **Farm 4C Echo** (bosses in the world or a dungeon), **Nightmare Nest**, **Tacet Suppression**, **Forgery
  Challenge**, **Simulation Challenge**, **Auto Weekly Garden**, **Merge Discarded Echoes** (needs 1000 discarded
  Echoes, like on PC).
- **Livestream Code Redemption**: enters the latest livestream codes and claims the mail. Like on PC, it is listed
  only until the codes expire.

**Triggers** run on their own while you play: **Auto Combat** (character-aware rotations for the whole roster),
**Auto Pick**, **Auto Login**, **Skip Dialog** and **Fast Travel**.

**And also**

- A floating panel over the game: the running task, Pause/Stop, a task picker and the trigger switches. Opening it
  pauses the running task until you close it.
- Schedules: run a task daily, weekly, monthly, once, or every N days or hours, optionally closing the game afterwards.
  Tasks can also be started from a root shell or Tasker.
- Notifications on the phone and to Bark, Discord, Telegram, WeCom, QQ Bot, PushPlus, ntfy or e-mail. Errors come with
  a screenshot, with the UID blurred.
- Your own tasks as JavaScript, with an editor, snippets and a touch recorder, plus a template editor for your own
  image templates.
- Diagnosis tools (screenshot, OCR on the screen, thread dump) and a live, filterable engine log.
- Waveplate refills only ever spend **Waveplate Crystals**. A refill that would use Crystal Solvent or Astrite is
  cancelled, never confirmed.

## Requirements

| Requirement   | Details                                                                                                                                                        |
| ------------- | -------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| Phone         | Rooted with Magisk, KernelSU or APatch. Android 11 or newer, 64-bit ARM (arm64-v8a).                                                                           |
| Game          | Wuthering Waves for Android. The Global client (`com.kurogame.wutheringwaves.global`) is the default; other clients can be chosen in Settings › Game.          |
| Game settings | Language **English**. The **default touch HUD layout** (don't move buttons with the HUD editor). Landscape, with the game in the foreground while a task runs. |
| Tested on     | OnePlus 12 (3168×1440). Other screen sizes should work but are untested; Settings › Touch Controls has the screen insets if taps land off target.              |

Nothing runs on a server. The app talks only to its own root engine on the phone, and to the notification services
you set up yourself.

## Install

1. Download `OK-WUWA-4.0.02.apk` from the [latest release](../../releases/latest) and install it (allow installs
   from your browser or file manager when Android asks).
2. Open **OK-WUWA**. On **Home › Setup**, tap **Check** and allow the root prompt (Magisk, KernelSU or APatch),
   then **Grant all with root**. That grants the overlay and notification permissions and unrestricted battery use,
   so Android doesn't stop the app in the background. You can also allow them one by one.
3. Tap **Start engine**. The engine is a separate root process: it keeps running when you close the app, and the app
   reconnects to it.
4. Tap **Launch game**, log in (or turn on the **Auto Login** trigger), and start a task from **Tasks** or from the
   floating panel.

To update, install the new APK over the old one. The engine restarts by itself with the new version.

## Using it

| Page      | What it's for                                                                                |
| --------- | -------------------------------------------------------------------------------------------- |
| Home      | Engine start/stop, game launch, live preview of what the engine sees, setup status.          |
| Tasks     | One-time tasks and their options. Start, stop, or queue them.                                |
| Triggers  | Background tasks that act whenever their moment comes, e.g. Auto Combat when a fight starts. |
| Schedule  | Timed runs, with a time limit and "exit after task".                                         |
| Script    | JavaScript tasks with an editor, snippets, a guide and a touch recorder.                     |
| Templates | Mark up screenshots to make image templates for your scripts.                                |
| Diagnosis | Screenshot, OCR, thread dump, and the screenshots tasks save on errors.                      |
| Logs      | Live engine log with level and text filters.                                                 |
| Settings  | App options and the engine's global options (below).                                         |

<details>
<summary><b>More screenshots</b></summary>
<br>
<p align="center">
  <img src="docs/images/home_light.png" width="30%" alt="Home in the light theme">
</p>
<p align="center">
  <img src="docs/images/overlay_triggers.png" width="92%" alt="The floating panel's Triggers tab over the game">
</p>

</details>

<details>
<summary><b>Settings explained</b></summary>

- **Basic Options**: start the game when the app starts, exit the app when the game exits, **Trigger Interval**
  (time between trigger checks; raise it to save battery), and **Enable Blur** (an opaque patch over the UID at the
  bottom right, against OLED burn-in; touches still reach the game).
- **Game**: which client to use, and whether a task launches the game when it isn't in front.
- **Character Config**: Iuno C6, Roccia C6, Chisa DPS, Suoming DPS, as on PC.
- **Monthly Card Config**: the local hour the Lunite pop-up appears (server reset). Decimals are allowed for
  half-hour time zones, e.g. `1.5` for 01:30.
- **Touch Controls**: tap duration, joystick radius, and the screen's UI insets.
- **Notification**: system notifications and message forwarding to the services listed above.

</details>

<details>
<summary><b>Schedules and the lock screen</b></summary>

When a schedule fires, the app starts the engine if needed, turns the screen on and starts the task. The game needs an
unlocked, lit screen. With a PIN, pattern or fingerprint lock, a scheduled run waits on the lock screen with a
notification until you unlock. A swipe-only lock is dismissed automatically. The screen stays on while a task runs.

</details>

<details>
<summary><b>Start a task from a root shell or Tasker</b></summary>

Like `ok-ww.exe -t DailyTask -e` on PC:

```sh
su -c "am start-foreground-service -n com.okww.android/.service.EngineService -a com.okww.android.RUN_TASK --es task DailyTask --ez exit true"
```

`task` is the task's number on the Tasks page (`1`), its class name (`DailyTask`) or part of its name (`forgery`).
`--ez exit true` closes the game and the engine when the task is done. In Tasker, use _Run Shell_ with _Use Root_.
Only root can send this; the service is not exported.

</details>

<details>
<summary><b>Custom scripts</b></summary>

Scripts are JavaScript files in `/data/local/tmp/okww/ok_tasks` and show up as tasks. They use the same API names as
ok-script's Python custom tasks (`click`, `ocr`, `find_one`, `wait_click_ocr`, `send_key`, `swipe`, `log_info`, …).
The Script page has an editor, snippets, a guide, and a recorder that turns your taps and swipes into code. Templates
made on the Templates page can be found by name.

</details>

<details>
<summary><b>Where files are kept</b></summary>

Everything the engine stores is in `/data/local/tmp/okww` (readable with root):

- `configs/`: task and global settings
- `logs/`: daily logs and thread dumps; `engine.out` is the engine's console output
- `screenshots/`: screenshots saved on warnings and errors and from Diagnosis (kept 7 days, UID always blurred)
- `ok_tasks/`: your scripts and their templates
- `ok_templates/`: Templates page screenshots and annotations

Uninstalling the app doesn't remove this folder. To remove everything:
`su -c "pkill -f okww_engine; rm -rf /data/local/tmp/okww"`.

</details>

## Troubleshooting

- **A task does nothing**: the game must be in front and in landscape. The engine waits while another app is in front.
- **Taps land in the wrong place**: check Settings › Touch Controls and that the HUD layout is the default one.
- **Auto Combat locks on but doesn't attack**: every character needs a main Echo equipped (the Echo skill shows at
  the bottom right), as on PC.
- **Farm 4C Echo stops with "ahead of your story progress"**: the boss is in a region your story hasn't reached.
  The task cancels the game's "arrive early?" dialog instead of travelling ahead; pick an earlier boss.
- **Recognition is unreliable**: keep a stable frame rate (lower the graphics settings if the game stutters) and the
  default brightness.
- **Something failed**: **Diagnosis** shows the screenshot saved with the error, and **Logs** the message. Home ›
  _engine.out_ shows engine start-up errors.

Reports are welcome in the issue tracker. Include the log lines and, if possible, the Diagnosis screenshot. Check
that your UID is blurred before posting.

## Not ported

- PC tasks that only work with the Chinese client (Cultivation, Enhance Echo, Change Echo main stat) and
  multi-account tasks.
- PC-only settings: window resizing, DirectX, hotkeys, tray, shortcuts, cloud game, MCP server.

## How it works

```
 App (Compose UI, overlay, schedules)  <-- localhost TCP + token -->  Root engine (app_process as root)
                                                                       - screen capture (virtual display)
                                                                       - template matching (OpenCV), OCR and
                                                                         Echo detection (ONNX Runtime)
                                                                       - ok-script framework port + ok-ww tasks
                                                                       - touch injection (InputManager)
```

The engine is started from the app with `su` and runs from the installed APK, so it keeps working when the app is
closed. `docs/ipc.md` describes the protocol between app and engine, and
`docs/PORTING.md` explains how the Python code maps to Kotlin and how to port upstream changes.

## Building from source

Requirements: JDK 17 or newer (21 recommended) and the Android SDK (compile SDK 36).

```sh
./gradlew :app:distApk                              # release APK -> dist/OK-WUWA-<version>.apk
./gradlew :engine:test :app:testDebugUnitTest       # unit and screenshot tests
tools/readme_shots.sh                               # re-render the README screenshots (no device needed)
```

The version lives in `gradle.properties` (`okww.versionName`, `okww.versionCode`). Release signing reads a
git-ignored `keystore.properties` in the project root:

```properties
storeFile=keystore/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

or the environment variables `OKWW_KEYSTORE`, `OKWW_KEYSTORE_PASSWORD`, `OKWW_KEY_ALIAS` and `OKWW_KEY_PASSWORD`.
Without either, the release build is signed with your local debug key.

## Credits

OK-WUWA exists because of the work of the [ok-wuthering-waves](https://github.com/ok-oldking/ok-wuthering-waves)
developers, [ok-oldking](https://github.com/ok-oldking) and all contributors. Their task logic, combat rotations,
templates, task icons and Echo model are the heart of this app, and the framework concepts come from their
[ok-script](https://github.com/ok-oldking/ok-script). If you play on PC, use the original. Upstream in turn thanks
[lazydog28/mc_auto_boss](https://github.com/lazydog28/mc_auto_boss) and [ok-oldking/OnnxOCR](https://github.com/ok-oldking/OnnxOCR).

Also built with: [scrcpy](https://github.com/Genymobile/scrcpy) techniques for capture and input from a root process
(Apache-2.0), [OpenCV](https://opencv.org) (Apache-2.0), [ONNX Runtime](https://github.com/microsoft/onnxruntime)
(MIT), [PaddleOCR](https://github.com/PaddlePaddle/PaddleOCR) models (Apache-2.0),
[Mozilla Rhino](https://github.com/mozilla/rhino) (MPL-2.0), [Material Symbols](https://github.com/google/material-design-icons)
(Apache-2.0), and AndroidX, Jetpack Compose and Kotlin (Apache-2.0). The app's About page lists them too.

## Disclaimer

This is an unofficial fan project. It is not affiliated with, endorsed by or supported by Kuro Games, and it is not
an official release of ok-wuthering-waves; please don't report problems with this app to the upstream developers.
Wuthering Waves and its assets are trademarks and copyright of Kuro Games. Automating a game may break its terms of
service. Use this app at your own risk.

## License

[GNU Affero General Public License v3.0](LICENSE.txt), the same as ok-wuthering-waves, which this app is derived
from. The ok-script concepts and code it builds on are under ok-script's own license (Apache-2.0 with the Commons
Clause and additional terms).
