# Gaps

Open issues and features not yet implemented.

## Implementation

Iteration 1 (2026-10-26) built a hello-world Android app with a pub
workspace, logging, tests, linting and CI that builds the APK.

Iteration 2 (2026-10-26) replaced the home screen with a launcher grid of
sub-apps and added the first one, a markdown editor with a 1x1 home
screen widget per file.

- **No release signing key.** CI signs the APK with the debug key until
  the `ANDROID_KEYSTORE*` secrets are set (see
  [docs/android.md](docs/android.md)). A script to create the keystore
  and upload the secrets, like shireitou's `scripts/android-keystore`, is
  not written.
- **Releases are debug-signed until the key exists.** The release
  workflow publishes `v*` tags, but without the `ANDROID_KEYSTORE*`
  secrets each release is a debug-signed prerelease. Once the key is
  set, the first signed release cannot update an install of an earlier
  debug-signed one; it has to be uninstalled first.
- **No app icon.** The app uses Flutter's default launcher icon.
- **No device tests.** There are no `integration_test` tests run on an
  emulator, so CI does not start the app on Android. The Kotlin code (the
  documents channel and the widget) is only compiled by CI, not tested;
  the widget's placement, configuration and tap flows were not tried on a
  device.
- **No license.** The repository has no `LICENSE` file.

## Markdown editor

- **External changes are not detected.** If another app (or a sync
  client) changes the file while it is open, the editor keeps its text
  and the next save overwrites the other change. It could re-read the
  file when the app resumes and compare modification times.
- **No undo or search.** The editor has a formatting ribbon, but no undo/redo
  buttons or in-file search.
- **Relative markdown file links are not opened.** Tapping a relative
  link such as `other.md` in the preview shows an unsupported-link message
  instead of resolving and opening the target file in the editor.
- **Links in edit mode are plain text.** Links are only clickable in the
  rendered preview, not in the monospace text editor.
- **Heading inline formatting in preview.** Headings with inline
  formatting (bold, code, links) render as plain heading text in the
  preview because the heading builder uses `element.textContent` to
  attach anchor keys.
- **Large files.** The whole file is read and written on each save;
  multi-megabyte files will be slow.
- **Pinning is untested across home screens.** Some home screens may run
  the configure activity for a widget pinned from the app. It skips the
  picker when the widget was pinned in the last minute, so a reconfigure
  started within that minute also closes without asking for a file.
- **Persisted permissions are never released.** Removing a widget or a
  recent file keeps the app's grant. Android caps persisted grants per app
  (128 before Android 11, 512 since), so a long-lived install could hit
  the cap. Grants no widget or recent file uses could be released with
  `releasePersistableUriPermission`.
- **Widget names go stale.** The widget shows the file name from when it
  was placed; a renamed file keeps the old label until reconfigured.
- **Widgets outside a persisted root folder cannot recover from atomic
  replaces.** If another app deletes and recreates a file outside any
  persisted Quick Open root folder (or on a provider whose single-file
  document IDs differ from its tree document IDs), the widget shows an
  error and must be reconfigured.
- **Some providers may not support truncating writes.** Saves open the
  file with mode `"wt"`; a provider that rejects it shows a save error.
- **Recent files are not pruned** when their file is deleted or the
  permission is lost; opening one shows the load error.

## Quick open

Iteration 3 (2026-10-28) added a saved root folder and a quick open page
with fzf-style fuzzy matching, reached from the app bars.

- **Not tried on a device.** The folder picker, the tree listing and
  opening, saving and pinning files found through the folder grant were
  only compiled, not run. Providers differ in how they handle tree URIs;
  the local storage and Google Drive providers are the ones to check
  first.
- **Every file is listed, not just markdown.** Opening an image or other
  binary file shows it as text, and saving would overwrite it. Quick open
  could filter by extension or MIME type, or the editor could refuse
  non-text files.
- **Listing is re-run on every open.** The cached list shows at once, but
  each open lists the whole tree again, one provider query per folder. A
  large tree on a slow provider (such as a cloud drive) costs time and
  battery. The listing could be kept between sessions, refreshed only
  when older than some age, or limited to changed folders.
- **The 20,000-file limit is silent.** A larger folder is cut off without
  saying so.
- **Large listings rank on the UI thread.** Each keystroke scores every
  file on the main isolate; tens of thousands of files may stutter.
  Ranking could move to an isolate (`compute`), or the query could be
  debounced.
- **Changing the folder keeps the old grant**, adding to the persisted
  permissions gap above. The old tree's grant can only be released once
  no recent file or widget uses a file below it.
- **One root folder.** Several roots, or switching between saved ones,
  are not supported.
- **Quick open always lands above the launcher.** Opening from the files
  page closes it, so back from the editor goes to the launcher rather
  than the files page.

## Navigation sidebar

- **Only recent files are listed inline.** The sidebar's Files section
  offers Quick Open and recent files, rather than browsing the saved root
  folder's directory tree inline.
- **Only ATX headings are outlined.** Setext-style headings (`===` /
  `---` underlines) are not parsed into the document outline.
- **Jumping to a heading in edit mode focuses the text field.** Tapping
  an outline heading while editing moves the cursor and requests focus,
  which may bring up the soft keyboard even when browsing.

## Live file editor widget

- **Not yet tested on a device or compiled locally.** The new Kotlin code
  (`LiveFileContent.kt`, `LiveFileWidget.kt`, `LiveFileWidgetEditActivity.kt`,
  `LiveFileWidgetQuickAddActivity.kt`, `QuickChecklistWidget.kt`) and Android
  XML resources have not been run on an Android device/emulator or compiled
  locally (no Android SDK in the local environment); CI builds the APK.
- **Line cap in the widget list.** `LiveFileContent.splitLines` caps the
  widget `ListView` at 500 lines (`MAX_WIDGET_LINES`) to keep
  `RemoteViewsService` responsive; lines past 500 are still editable in the
  Quick-Edit overlay and full editor.
- **No Kotlin unit tests yet.** `LiveFileContent` (checklist toggling,
  `insertLine`, inline markdown formatting, line splitting) is pure Kotlin,
  but `app/android/app/build.gradle.kts` does not yet configure JUnit tests.
- **Quick-add header detection is ATX-only.** `LiveFileContent.insertLine`
  skips leading ATX headings (`#`–`######`) and their trailing blank lines,
  so Setext headings (`===` / `---`) or YAML frontmatter are not skipped as
  headers.
- **Potential future enhancements:** configurable widget background
  opacity/theme. Also note that SAF document providers that do not emit
  `ContentResolver.notifyChange` on background syncs still require tapping
  Refresh.
