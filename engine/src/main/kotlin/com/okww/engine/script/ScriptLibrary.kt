package com.okww.engine.script

/** Snippet library and guide of the Script page (ok-script EditTaskTab template list, as JavaScript). */
object ScriptLibrary {
    data class Snippet(val category: String, val title: String, val code: String)

    val CATEGORIES = listOf("Mouse", "Key", "Control", "OCR", "Template Matching", "Box", "Game", "Logging", "Other")

    val SNIPPETS: List<Snippet> = listOf(
        // Mouse
        Snippet("Mouse", "Click (relative)", "click(0.5, 0.5) // x, y as 0..1 of the screen"),
        Snippet("Mouse", "Click and wait", "click(0.5, 0.5, 1) // sleep 1 s after the click"),
        Snippet("Mouse", "Click (pixels)", "click(1200, 640) // absolute pixels of the captured frame"),
        Snippet("Mouse", "Click screen centre", "click()"),
        Snippet("Mouse", "Long press", "long_press(0.5, 0.5, 1.5) // hold 1.5 s"),
        Snippet("Mouse", "Swipe", "swipe(0.3, 0.5, 0.7, 0.5, 0.5) // from x, y to x, y in 0.5 s"),
        // Key
        Snippet("Key", "Send key", "send_key('esc', 1) // key, sleep after"),
        Snippet("Key", "Open the Guidebook (F2)", "send_key('f2', 2)"),
        Snippet("Key", "Interact (F)", "send_key('f', 0.5)"),
        Snippet("Key", "Hold a key", "send_key_down('w')\nsleep(2)\nsend_key_up('w')"),
        Snippet("Key", "Android back", "back(1)"),
        Snippet("Key", "Type text", "input_text('hello')"),
        // Control
        Snippet("Control", "Sleep", "sleep(1)"),
        Snippet("Control", "Loop N times", "for (var i = 0; i < 10; i++) {\n    \n}"),
        Snippet("Control", "Loop forever", "while (true) {\n    \n}"),
        Snippet("Control", "Wait until", "var box = wait_until(function () {\n    return find_one('feature_name')\n}, 10) // condition, time out (s)"),
        Snippet("Control", "If found", "var box = find_one('feature_name')\nif (box) {\n    click_box(box, 1)\n} else {\n    log_info('not found')\n}"),
        Snippet("Control", "Try / catch", "try {\n    wait_click_feature('feature_name', 5)\n} catch (e) {\n    log_error('failed: ' + e.message)\n}"),
        Snippet("Control", "Finish with failure", "return false // in run(): the task ends as failed"),
        // OCR
        Snippet("OCR", "OCR region", "var texts = ocr(0, 0, 1, 1) // x, y, to_x, to_y\nfor (var i = 0; i < texts.length; i++) {\n    log_info(texts[i].name)\n}"),
        Snippet("OCR", "Find text", "var boxes = ocr(0.3, 0.7, 0.7, 1, 'Confirm')\nif (boxes.length > 0) click_box(boxes[0], 1)"),
        Snippet("OCR", "Find text (regex)", "var boxes = ocr(0, 0, 1, 1, /Claim|Confirm/i)"),
        Snippet("OCR", "Wait for text", "var boxes = wait_ocr(0, 0, 1, 1, 'Confirm', 10) // ..., time out (s)"),
        Snippet("OCR", "Wait and click text", "wait_click_ocr(0, 0, 1, 1, 'Confirm', 10, {after_sleep: 1})"),
        // Template Matching
        Snippet("Template Matching", "Find one", "var box = find_one('feature_name', 0.8) // name, threshold"),
        Snippet("Template Matching", "Find all", "var boxes = find_feature('feature_name', 0.8)"),
        Snippet("Template Matching", "Find in region", "var box = find_one('feature_name', {threshold: 0.8, box: box_of_screen(0.5, 0, 1, 0.5)})"),
        Snippet("Template Matching", "Wait for feature", "var box = wait_feature('feature_name', 10) // name, time out (s)"),
        Snippet("Template Matching", "Wait and click feature", "wait_click_feature('feature_name', 10, {after_sleep: 1})"),
        Snippet("Template Matching", "List feature names", "log_info(feature_names().join(', '))"),
        // Box
        Snippet("Box", "Click box", "click_box(box, 1) // box, sleep after"),
        Snippet("Box", "Region of the screen", "var region = box_of_screen(0, 0.5, 0.5, 1) // x, y, to_x, to_y"),
        Snippet("Box", "Box centre", "var cx = box.x + box.width / 2\nvar cy = box.y + box.height / 2"),
        // Game
        Snippet("Game", "Go to the main screen", "ensure_main()"),
        Snippet("Game", "In team and world?", "if (in_team_and_world()) {\n    \n}"),
        Snippet("Game", "Wait in team and world", "wait_in_team_and_world(10)"),
        Snippet("Game", "Open the F2 book", "open_f2_book()"),
        // Logging
        Snippet("Logging", "Log info", "log_info('message')"),
        Snippet("Logging", "Log info and notify", "log_info('message', true)"),
        Snippet("Logging", "Log error", "log_error('message')"),
        Snippet("Logging", "Show info", "info_set('Count', 1)"),
        Snippet("Logging", "Increase info", "info_incr('Count')"),
        Snippet("Logging", "Notification", "notification('message')"),
        Snippet("Logging", "Screenshot", "screenshot('name')"),
        // Other
        Snippet("Other", "Screen size", "log_info('frame ' + width + 'x' + height)"),
        Snippet("Other", "Fresh frame", "next_frame()"),
        Snippet("Other", "Kotlin task (advanced)", "task.openEscMenu() // any BaseWWTask method, camelCase"),
    )

    val GUIDE = """
Custom tasks are JavaScript files in <engine data>/ok_tasks (/data/local/tmp/okww/ok_tasks on the phone). Each file is a one-time task listed under "Custom Tasks" on the Tasks page and can be scheduled.

FILE LAYOUT
  // name: My Task
  // description: What it does
  function run() {
      click(0.5, 0.5)
      sleep(1)
      log_info('done')
  }
The `// key: value` lines at the top are the header (name defaults to the file name). Top-level code runs first, then run(). Returning false from run() marks the run as failed.

COORDINATES
Relative to the screen (captured frame): 0..1. click(x, y) is relative when 0 < x < 1 or 0 < y < 1, otherwise absolute frame pixels. Regions (ocr, box_of_screen) and swipe are relative when all values are <= 1. `width` / `height` are the frame size in pixels.

KEYWORD ARGUMENTS
Optional Python keyword arguments go in a trailing object: find_one('name', {threshold: 0.8, box: region}).

BOXES
ocr / find_* return boxes {name, x, y, width, height, confidence} in frame pixels (arrays for ocr / find_feature, a box or null otherwise).

API
Mouse: click(x, y, after_sleep=0) · click(box) · click() (centre) · long_press(x, y, seconds=1) · swipe(x1, y1, x2, y2, duration=0.5) · click_box(box, after_sleep=0, relative_x=0.5, relative_y=0.5)
Key: send_key(key, after_sleep=0) ('esc', 'f', 'f2', 'e', 'q', 'r', 'space', 'lshift', '1'..'3', ...) · send_key_down(key) · send_key_up(key) · back(after_sleep=0) · input_text(text)
Control: sleep(seconds) · wait_until(fn, time_out=10, settle_time) · next_frame()
OCR: ocr(x=0, y=0, to_x=1, to_y=1, match) · wait_ocr(x, y, to_x, to_y, match, time_out=10) · wait_click_ocr(x, y, to_x, to_y, match, time_out=10)
  match: a string (exact), a /regex/ or an array of them; keywords: box, threshold, target_height, raise_if_not_found, after_sleep, log
Template matching: find_feature(name, threshold) · find_one(name, threshold) · wait_feature(name, time_out=10) · wait_click_feature(name, time_out=10) (throws when not found unless {raise_if_not_found: false}) · feature_names()
  keywords: box, threshold, horizontal_variance, vertical_variance, use_gray_scale, after_sleep, settle_time
Box: box_of_screen(x, y, to_x=1, to_y=1, name)
Game: ensure_main(time_out=30) · in_team_and_world() · wait_in_team_and_world(time_out=10) · open_f2_book()
Logging: log_info(msg, notify=false, screenshot=false) · log_debug(msg) · log_warning(msg, notify, screenshot) · log_error(msg, notify) · print(...) · console.log(...) · info_set(key, value) · info_get(key) · info_incr(key, n=1) · notification(msg, title, error=false, tray=false, screenshot=false) · screenshot(name)
Advanced: `task` is the Kotlin task object (BaseWWTask methods in camelCase).

STOP / ERRORS
Stop works at every API call and inside long loops. try/catch cannot swallow a stop. Errors show the file and line number in the task info and in Logs.

RECORD
Record captures your taps and swipes on the touchscreen while the game is in front (switch to the game, play, come back, tap Stop Recording). The code replaces the body of run(): click(...) for taps, long_press(...) for held taps, swipe(...) for moves, with sleep(...) (0.1 s steps) in between. Loop options: No loop, Loop x times, Loop infinitely.
""".trim()
}
