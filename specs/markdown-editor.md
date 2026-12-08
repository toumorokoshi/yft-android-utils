# Markdown Editor

A sub-app that edits one markdown file on the device, saving as you type.

## Files

- Files are chosen with the Android system file picker (the Storage Access
  Framework), so any provider works: local storage, SD cards, and synced
  folders whose app exposes a document provider. No storage permission is
  requested.
- The app takes a persisted read and write permission for each chosen
  file, so it can reopen the file after a restart or from a widget.
- The first screen has:
  - **Open file**: pick an existing file. Any type can be picked, since
    providers report markdown under different MIME types.
  - **New file**: create a file, named `notes.md` by default, with the
    system "save as" picker.
  - **Folder**: the root folder [quick open](quick-open.md) searches, with
    a button to choose or change it.
  - **Recent**: the last 10 files opened, newest first. Tapping one opens
    it.
- The app bars of the first screen and the editor have a quick open
  button (see [quick-open.md](quick-open.md)) and a toggle button for
  the right-hand navigation sidebar, which shows Quick Open, recent files,
  and (in the editor) the document's heading outline.

## Editing

- The editor shows the file's text in a full-screen, monospace text field,
  with a horizontal formatting ribbon along the bottom (above the keyboard
  while editing) for headings (`H1`, `H2`, `H3`), bold, italic, inline code,
  bullet lists, checklists, blockquotes, and links.
- Edits are saved 750 ms after the last keystroke, when the app is hidden,
  and when the editor is closed. Writes are queued, so they reach the file
  in order, and a write replaces the whole file.
- The app bar shows the file name and the save status: loading, editing,
  saving, saved, or an error. A failed read offers a retry; a failed save
  is retried on the next edit.
- A toggle switches between the editor and a rendered, selectable preview
  (`flutter_markdown_plus`).
- Tapping a link in the preview:
  - An anchor link (`#heading`) scrolls the preview to the matching
    heading (using GitHub-style heading slugs with `-1`, `-2`, … suffixes
    for duplicate headings).
  - An external link (`http`, `https`, `mailto`, `tel`) opens in the
    default external app.
  - Missing headings, relative links, unsupported schemes, and launch
    failures show a message.

## Home screen widget

- A 1x1 widget, "Markdown file", opens one file in the editor.
- Placing the widget opens the system file picker; the chosen file is
  bound to that widget. Cancelling the picker removes the widget. On
  Android 12 and later the widget can be reconfigured to another file.
- The editor's **Add widget to home screen** dropdown button asks the home
  screen to add a widget for the open file (Android 8.0 and later), letting
  the user choose between **Markdown file**, **Live file editor**, **Quick
  checklist item**, and **To-do list**. The home screen shows its own prompt to
  place it, and the placed widget opens or binds that file without showing the
  picker. When the home screen cannot add widgets for apps, the editor says to
  add one from the widget list.
- The widget shows a document icon and the file name.
- Tapping it opens the app straight into the editor for that file, with
  the launcher behind it, replacing any editor already open.
- Access is the app's persisted permission for the file, not something
  the widget holds: it survives restarts, reboots and app updates, and
  ends when the app is uninstalled or its data is cleared, the permission
  is revoked, or the file is moved or deleted.
- When the file lives under a persisted [quick open](quick-open.md) root
  folder, the widget also records the folder tree URI and the file's
  relative path. If another app replaces the file and changes its
  document URI or revokes the per-file grant, tapping the widget
  re-resolves the file by its relative path under that folder and updates
  the widget to the new URI.
- If a widget tap still cannot open the file, the app shows an error
  message rather than silently ignoring the tap.
- The app only opens files it holds a persisted permission for, either
  for the file or for the root folder it was found in, so other apps
  cannot use the widget's intent to make it write to their files.

## Live file editor widget

- A resizable home screen widget (default 3×2), "Live file editor", displays
  the contents of a chosen file in a scrollable list and supports quick live
  editing directly from the home screen.
- Placing the widget opens the system file picker (if not already bound) and a
  configuration dialog to choose the file, font size (8–22 sp, default 11 sp),
  and default display mode (Markdown preview or Raw text). On Android 12 and
  later the widget can be reconfigured.
- The editor's **Add widget to home screen** dropdown also lets the user pin a
  live file editor widget for the open file (Android 8.0 and later).
- The widget header shows the file name and buttons to quick-add an item
  (`+`), toggle between **Markdown preview** and **Raw text**, refresh the
  file, or open the file in the full Flutter editor.
- Tapping `+` on the live file editor widget opens a lightweight floating
  Quick-Add dialog with a single-line text field, a "Add as checklist item
  (`- [ ]`)" checkbox (checked by default), and Cancel/Add actions (with IME
  Done/Send support). Submitting inserts the line at the top of the file, below
  any leading headers, without loading the full document in an editor and
  immediately refreshes any live file editor widgets bound to that file.
- In **Markdown preview** mode, checklist lines (`- [ ]` / `- [x]`) show a
  tappable checkbox that toggles the item directly in the file and updates the
  widget without opening an activity.
- Tapping the widget title or any text line opens a lightweight floating
  Quick-Edit overlay with a monospace text field, debounced autosave (750 ms,
  plus flush on pause/done), font-size `-`/`+` controls, a Markdown
  preview/edit toggle (with tappable checkboxes), and a button to jump to the
  full Flutter editor.
- Writes from the Quick-Add dialog, Quick-Edit overlay, or the Flutter
  markdown editor immediately refresh any live file editor widget bound to
  that file.
- While the widget's list factory is active, it registers a `ContentObserver` on
  the resolved document URI so external edits (e.g., from sync apps or other
  editors) automatically refresh the widget after a short debounce, skipping
  notifications triggered by the app's own writes.

## Quick checklist item widget

- A 1×1 home screen widget, "Quick checklist item", binds a chosen file (via
  the system file picker when placed, reconfigurable on Android 12 and later).
- Tapping it opens the floating Quick-Add dialog directly for that file so
  new checklist tasks (`- [ ] ...`) or plain list items can be inserted at the
  top (below any leading headers) in one tap and immediately reflected in any
  live file editor or to-do list widgets bound to the same file.

## To-do list widget

- A resizable home screen widget (default 3×2), "To-do list", uses a chosen
  markdown file as the source for a to-do list and general notes.
- Placing the widget opens the system file picker (if not already bound) and a
  configuration dialog to choose the file and font size (8–22 sp, default
  11 sp). On Android 12 and later the widget can be reconfigured. It can also
  be pinned directly from the editor's **Add widget to home screen** dropdown.
- New to-do items (`+` button) are inserted at the top of the list (below any
  leading headers) via the floating Quick-Add dialog.
- Checked checklist items (`- [x]`) are hidden from the widget view by default;
  a header toggle button switches between hiding and showing checked items so
  completed tasks can be recovered by unchecking them.
- A header note button opens the floating Quick-Add dialog in note mode to
  append general notes to the bottom of the file, and non-checklist note lines
  render underneath the to-do list items.
- Writes from the Quick-Add dialog, Quick-Edit overlay, Flutter markdown
  editor, or external edits (`ContentObserver`) automatically refresh any to-do
  list widgets bound to that file.
