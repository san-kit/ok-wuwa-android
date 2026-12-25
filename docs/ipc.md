# Engine IPC protocol

The root engine process (`com.okww.server.ServerMain`, started through `su` + `app_process`)
listens on **TCP 127.0.0.1:47391** (port configurable with `--port`). Transport: UTF-8 **JSON lines**
(one JSON object per `\n`-terminated line) in both directions.

From the Mac during development: `adb forward tcp:47391 tcp:47391` and use `tools/engine_client.py`.

## Handshake

1. Client sends `{"auth":"<token>"}` (token passed to the engine with `--token`; the app generates
   and stores a random token and passes it when launching the engine).
2. Server replies `{"event":"hello","data":{"version":"4.0.02","versionCode":4000200,"pid":1234,"apk":"/data/app/.../base.apk","apkMtime":1735000000000}}`
   or closes the socket on a bad token. If `apk`/`apkMtime` differ from the app's current
   `applicationInfo.sourceDir` / `File(sourceDir).lastModified()`, the app was updated: send `shutdown`,
   wait for the port to close and launch the engine again.

## Launching the engine (done by the app)

```sh
su -c 'mkdir -p /data/local/tmp/okww && cd /data/local/tmp/okww && \
  (CLASSPATH=<apk> setsid app_process -Djava.library.path=<nativeLibDir> /system/bin --nice-name=okww_engine \
     com.okww.server.ServerMain --token <token> --port 47391 --data /data/local/tmp/okww \
     --apk <apk> --libdir <nativeLibDir> > /data/local/tmp/okww/engine.out 2>&1 < /dev/null &)'
```

- `<apk>` = `applicationInfo.sourceDir`, `<nativeLibDir>` = `applicationInfo.nativeLibraryDir`
  (the APK uses legacy packaging so the `.so` files are extracted there).
- `<token>`: random 32 hex chars generated once by the app and kept in its SharedPreferences.
- The engine outlives the app process (setsid). It exits on `shutdown`, or when `su` is revoked.
- Engine data (configs, logs, screenshots) lives in `/data/local/tmp/okww` (root owned).
- Startup takes ~1-3 s; connect with retries for ~20 s. `engine.out` holds early crash output.
- Check whether an engine is already running by connecting to the port first.

## Requests / responses

Request: `{"id": 7, "cmd": "startTask", "args": {"task": "TacetTask"}}`
Response: `{"id": 7, "ok": true, "data": {...}}` or `{"id": 7, "ok": false, "error": "message"}`.

Several clients may be connected at once (app + overlay + debug). Events are broadcast to all. A client that
falls more than 4,000,000 characters of events behind (stopped reading) is disconnected; replies to its own
requests (a full-size `debug.frame` PNG is ~5 MB) do not count toward that.

| cmd                 | args                                                  | data                                                                                                                                                                                        |
| ------------------- | ----------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `ping`              | –                                                     | `{"time": <ms>}`                                                                                                                                                                            |
| `getState`          | –                                                     | **State** (below)                                                                                                                                                                           |
| `startTask`         | `task` (class name), `exitAfter` (bool, optional)     | – enables the one-time task and unpauses the executor; `exitAfter` = ok-script `-e` (close the game and exit after it)                                                                      |
| `stopTask`          | `task` (optional)                                     | – no task: stops the running one-time task and clears the queue; with `task`: stops it if running, else removes it from the queue                                                           |
| `setTriggerEnabled` | `task`, `enabled` (bool)                              | –                                                                                                                                                                                           |
| `pause`             | `auto` (bool, optional)                               | – pauses the executor (all tasks). `auto`: the floating panel's pause, tied to this connection: if the connection closes before a `resume` or a plain `pause`, the engine resumes by itself |
| `resume`            | –                                                     | – unpauses (trigger tasks run when enabled)                                                                                                                                                 |
| `setConfig`         | `task`, `key`, `value`                                | `{"error": null}` or `{"error":"msg"}`                                                                                                                                                      |
| `setGlobalConfig`   | `option`, `key`, `value`                              | same                                                                                                                                                                                        |
| `resetConfig`       | `task`                                                | –                                                                                                                                                                                           |
| `screenshot`        | `maxWidth` (int, default 960), `quality` (default 70) | `{"jpeg": "<base64>", "width": w, "height": h}`                                                                                                                                             |
| `getLogs`           | `limit` (default 300)                                 | `{"logs": [LogLine...]}`                                                                                                                                                                    |
| `shutdown`          | –                                                     | – engine exits                                                                                                                                                                              |
| `debug.*`           | see below                                             | development helpers                                                                                                                                                                         |
| `templates.*`       | see [Templates page](#templates-page)                 | template screenshots, feature boxes and their export                                                                                                                                        |
| `diagnosis.*`       | see [Diagnosis page](#diagnosis-page)                 | capture, full-frame OCR, thread dumps, screenshot viewer                                                                                                                                    |

### State

```json
{
  "version": "4.0.02",
  "paused": false,
  "currentTask": "TacetTask" | null,
  "capture": {"width": 2376, "height": 1080, "display": "3168x1440", "fps": 29.8},
  "game": {"package": "com.kurogame.wutheringwaves.global", "inFront": true},
  "tasks": [
    {
      "id": "TacetTask",               // class name, stable id used in commands
      "name": "Tacet Field",           // display name
      "description": "...",
      "group": "Daily Activities" | null,
      "type": "onetime" | "trigger",
      "schedulable": true,             // ok-script support_schedule_task (offered on the Schedule page)
      "enabled": true,
      "status": "Running" | "Paused" | "In Queue" | "Not Started" | "Enabled" | "Disabled",
      "info": {"Log": "...", "Echo Count": 3},   // live info panel (values: string/number/bool/list)
      "config": {"Which Tacet Suppression to Farm": 1, ...},   // current values (keys starting with "_" are hidden)
      "configDefaults": {...},
      "configDescription": {"key": "help text"},
      "configType": {"key": {"type": "drop_down", "options": ["a","b"], "subConfigs": {"a": ["other key"]}}}
    }
  ],
  "globalConfigs": [
    {"name": "Game Hotkey", "description": "...", "config": {...}, "configDescription": {...}, "configType": {...}}
  ]
}
```

Config value types follow the defaults: bool, int, double, string, list of strings.
`configType.type` is one of `drop_down` (single choice from `options`), `multi_selection`
(list of chosen `options`), `text_edit` (multi-line string), `hidden`.
`subConfigs` (ok-script `sub_configs`) maps an option value (`"true"`/`"false"` for booleans) to keys that are shown
right below the option only while it has that value.

## Templates page

Port of ok-script's Templates tab + Markup editor. Screenshots are kept in `<data>/ok_templates` (`N.png`, next free
number) with an ok-script compatible `coco_annotations.json` (`images {id,file_name,width,height}`,
`annotations {id,image_id,category_id,bbox:[x,y,w,h],area,iscrowd}`, `categories {id,name,supercategory}`).
`templates.generate` exports every box as a split crop `{name}_{W}x{H}_{x}_{y}.png` (W x H = screenshot size;
`box_*` names become white crops) into `<data>/ok_tasks/assets/templates`, which the engine reads as an extra template
source (after the APK's and `<data>/templates`; like ok-script a crop there never replaces a built-in template of the
same name, and files with other names are ignored). The feature set is reloaded, so custom scripts can
`find_one('name')` right away. Errors are returned as `{"ok": false, "error": "..."}`.

| cmd                        | args                                                                        | data                                                                                                                                                                                                                                                                                              |
| -------------------------- | --------------------------------------------------------------------------- | ------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `templates.list`           | –                                                                           | `{"dir": ".../ok_templates", "target": ".../ok_tasks/assets/templates", "images": [{"file": "3.png", "width": 2376, "height": 1080, "created": <ms, file mtime>, "categories": ["btn_ok", ...]}] (newest first), "categories": [all feature names, sorted]}`                                      |
| `templates.screenshot`     | –                                                                           | `{"file": "4.png"}` — saves the current frame (error `no frame` without capture)                                                                                                                                                                                                                  |
| `templates.image`          | `file`, `maxWidth` (optional), `quality` (JPEG, default 80)                 | with `maxWidth`: `{"jpeg": base64, "width", "height", "imageWidth", "imageHeight"}` (downscaled thumbnail); without: `{"png": base64, "width", "height", ...}` full size                                                                                                                          |
| `templates.annotations`    | `file`                                                                      | `{"file", "width", "height", "annotations": [{"name", "x", "y", "width", "height"}], "owners": {"name": "file", ...}}` (`owners`: image of every feature name, for name validation)                                                                                                               |
| `templates.setAnnotations` | `file`, `annotations`: `[{"name", "x", "y", "width", "height"}]` (image px) | same as `templates.annotations` — replaces that image's boxes (clamped to the image). Errors: `Name required`, `Already exists in '<file>'` (a name may only be used by one image, and once per image), invalid characters (`<>:"/\|?*`), `Invalid bounding box`                                  |
| `templates.delete`         | `file`                                                                      | – deletes the image and its boxes (unused categories are dropped)                                                                                                                                                                                                                                 |
| `templates.generate`       | –                                                                           | `{"target": path, "count": n, "files": [crop file names]}`. Errors: `No annotations to save.`, `Multiple boxes found for category <name>`, `Feature filename collision for '<name>'`, invalid geometry. Stale crops from earlier exports are removed; a failed export leaves the folder untouched |

## Diagnosis page

Port of ok-script's Diagnosis page (`ui/qt/debug/diagnosis_page.py`). Screenshots live in `<data>/screenshots`
with ok-script's naming (`core/screenshot.py`): a screenshot named `log/log_error` is saved as
`<data>/screenshots/log/<yyyy-MM-dd_HH-mm-ss-SSS>_log_error_original.png` (whitespace → `_`, characters invalid in file
names removed, `..` folder parts dropped; `_2`, `_3`… appended when the stem exists). When boxes are drawn, a
`<same stem>_boxed.png` with red rectangles and `#<n> <ASCII text>_<confidence %>` labels is written next to it. Task
screenshots (`task.screenshot(name)`, `error/…`, `log/log_error`, `script/<name>`) are saved asynchronously by the
executor and still pruned after 7 days; `diagnosis.capture` / `diagnosis.ocr` write synchronously and return the file.
All `file` values are paths relative to the screenshots folder (`/`-separated); anything that would leave the folder or
is not a `.png` is rejected with `Invalid screenshot path: …`.

| cmd                     | args                                                        | data                                                                                                                                                                                                                                                                                                                                                              |
| ----------------------- | ----------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `diagnosis.capture`     | –                                                           | `{"file": "2024-05-01_12-30-45-123_capture_original.png"}` — saves the latest frame. Error `no frame` without capture                                                                                                                                                                                                                                             |
| `diagnosis.ocr`         | –                                                           | `{"file": "<stem>_ocr_original.png", "ms": n, "texts": ["Start", ...], "boxes": [{"text", "confidence", "x", "y", "width", "height"}]}` — full-frame OCR on the latest frame (works while the executor is paused; threshold 0.2, sorted top to bottom); saves the original and, when text was found, `<stem>_ocr_boxed.png`. Errors `OCR unavailable`, `no frame` |
| `diagnosis.shots`       | `limit` (default 200, max 1000)                             | `{"dir": path, "shots": [{"stem": "log/<stamp>_log_error", "title": "log_error", "folder": "log", "time": <ms, newest file mtime>, "files": {"original": "log/..._original.png", "boxed": "log/..._boxed.png"}}]}` newest first, sub folders included; `title` is the name without the time prefix; files without a suffix count as `original`                    |
| `diagnosis.image`       | `file`, `maxWidth` (optional), `quality` (JPEG, default 80) | with `maxWidth`: `{"jpeg": base64, "width", "height", "imageWidth", "imageHeight"}` (downscaled when wider); without: `{"png": base64, "width", "height", "imageWidth", "imageHeight"}` (file bytes). Error `Screenshot not found`                                                                                                                                |
| `diagnosis.dumpThreads` | –                                                           | `{"path": "<data>/logs/thread_dumps.txt", "text": "..."}` — every JVM thread's stack (`Stack for thread <id> (Name: <name>, State: <state>[, daemon], priority <p>):` + `\tat` frames); the app shows the text since the file is root-owned                                                                                                                       |

## Events (server → all clients)

| event       | data                                                                                                                                                                                                                                                                                                                                                                                                                                                |
| ----------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `state`     | full **State**, sent whenever task enable/run/pause state changes (debounced ~200 ms)                                                                                                                                                                                                                                                                                                                                                               |
| `info`      | `{"task": "TacetTask", "info": {...}}` live info panel updates                                                                                                                                                                                                                                                                                                                                                                                      |
| `log`       | **LogLine** `{"time": ms, "level": "INFO", "tag": "TacetTask", "message": "..."}` (INFO and above)                                                                                                                                                                                                                                                                                                                                                  |
| `notify`    | `{"title": "...", "message": "...", "error": false, "tray": true}` — show a notification (when Notification › System Notification is on); `tray: false` is ok-script's toast ("Stopped", the exit-after-task message, `notification()` from tasks/scripts), shown as a quiet notification that is removed after 8 s. The engine also forwards every message to the enabled providers (Bark, Discord, Telegram, WeCom, QQ Bot, PushPlus, ntfy, SMTP) |
| `exit`      | `{"reason": "exit after task"}` — "Exit After Task": the game was closed and the engine exits; the app stops its service. `{"reason": "game exited"}` — Basic Options › Exit App when Game Exits: the game process ended, the engine exits                                                                                                                                                                                                          |
| `blur`      | `{"width","height","patches":[{"x","y","width","height","png"}]}` — Basic Options › Enable Blur: patches (frame coordinates, base64 PNG) the app shows over the game UID; sent only when they change, and only if the engine cannot draw them itself (normally it puts opaque, touch-through SurfaceFlinger layers on the display)                                                                                                                  |
| `blurClear` | `{}` — remove the blur patches (option off, game not on screen, or the engine took over drawing them)                                                                                                                                                                                                                                                                                                                                               |

## Debug commands (used from the Mac)

| cmd                     | args                                                         | data                                              |
| ----------------------- | ------------------------------------------------------------ | ------------------------------------------------- |
| `debug.tap`             | `x`,`y` (display px) , `ms`                                  | –                                                 |
| `debug.swipe`           | `x1`,`y1`,`x2`,`y2`,`ms`                                     | –                                                 |
| `debug.saveFrame`       | `path` (on device)                                           | `{"path":..}` full-res PNG of the current capture |
| `debug.frame`           | `format` ("png")                                             | `{"png": base64}` full capture-res frame          |
| `debug.find`            | `feature`, `threshold`, `box` ([x,y,w,h] frame px, optional) | `{"boxes": [...]}`                                |
| `debug.ocr`             | `x`,`y`,`toX`,`toY` (relative)                               | `{"boxes": [...]}`                                |
| `debug.reloadTemplates` | –                                                            | –                                                 |
| `debug.key`             | `key` (PC key name, e.g. "e") , `downTime`                   | – runs the mobile key mapping                     |
