# Files screen UX enhancements

Agreed design for the Files screen improvements of 2026-11-30. This is the plan the
implementation follows; deviations are called out below, not made silently.

## Agreed decisions

### Navigation and path

1. **Back exits Files in one press (amended 2026-12-02).** Top header Back returns to the
   previous screen immediately in one tap. System/device Back rewinds through the in-session
   browsed path history until the user reaches the directory where they entered Files, where a
   double Back press within 2 s exits the Files destination. The text editor's `BackHandler` and
   open sheets/dialogs still take precedence first. The phone floating nav is hidden on Files and
   replaced by a sticky footer bar holding Upload, New Folder, Sort, Hidden, and Transfer Receipts.
2. **Sticky compact path and search header (amended 2026-12-02).** The compact path bar
   (folder icon, current folder name, parent up arrow, and inline absolute-path reveal button)
   and the full-width `Search this folder` field live in a fixed sticky container above the
   scrollable listing, so scrolling a directory keeps navigation and filtering pinned on screen.

### Row interactions and selection

3. **Long press opens the options sheet (amended 2026-12-02)** on every row (files and
   folders), using the same `FileActionsOverflow` sheet as the 48 dp overflow icon, which stays
   for discoverability and keyboard access. Both files and folders expose "Select for node copy":
   directory node copies recursively create subdirectories on the destination node, copy all
   descendant files with per-file collision preflight/receipts, and create empty leaf directories.
   Download and text edit remain file-only actions.
4. **Selection is staged app state.** `selectedPaths` moves out of `FilesScreen` into
   `FilesViewModel`, keyed by its source node. It survives directory navigation and node switches.
   It is cleared by Clear, by a completed copy, by leaving Files, or when the source node no
   longer exists (with a short status message).
5. **Staged selection survives process death.** The agreed mechanism was `SavedStateHandle`,
   but `FilesViewModel` is an app-scoped Koin `single` and `feature:files` has no saved-state
   dependency on commonMain. The KMP-safe equivalent is the app's DataStore-backed
   `UserPreferences` (`pendingNodeCopySourceId`, `pendingNodeCopyPaths`), read at startup and
   written on every mutation. This is the one deliberate deviation from the interview.
6. **"Copy here"** appears in the fixed section whenever the currently browsed node differs from
   the staged source node. It copies the staged paths into `netFiles.currentPath` on the current
   node and runs the same collision/100 MB preflight as the dialog. The dialog remains available
   for choosing another target node or directory.
7. **Two-row contextual selection card (amended 2026-12-02).** When items are staged, a fixed
   bordered card above the path bar renders a dedicated header row (`N selected · name` / staged
   source + `Clear` pill) above the action row (tonal Rename, Move, Delete icon buttons on the
   left and a single-line `Copy to node` / `Copy here` CTA pill on the right) so neither the
   selection label nor the CTA crushes or wraps on compact phone widths. Container/text/button
   colors use explicit Material 3 roles (`surfaceContainerHigh`, `onSurface`, `onSurfaceVariant`,
   `primary`/`onPrimary` for the CTA); error actions use the theme's `error` role. No
   default-content color is left implicit.

### Folder size

8. A folder row shows the **recursive on-disk size** of all descendants, labelled "on disk"
   because `du -sk` measures allocated KiB, not apparent file bytes. A descendant count is shown
   only when a captured probe carries one; the live probe no longer pays for a second walk.
9. The size comes from a **read-only `du -sk` probe** through the existing SSH transport seam:
   one round trip, queued through a single consumer after a short settle, cached per node/path
   for 60 s across navigation, and invalidated by a managed file operation. It is a read-only
   probe, so it writes no audit entry. (Performance amendment, 2026-12-01: the earlier
   four-at-a-time probe that wiped its cache on every navigation starved SFTP listings.)
10. While loading the row shows `—`; on failure it shows `—` with the reason, or the previous
    cached value marked stale. It never blocks browsing and never fabricates a number.
11. `RemoteFileSort.SIZE` uses the computed on-disk size for folders when known; folders with
    unknown size sort last, by name.

### Destination picker and robustness

12. The copy dialog gains an embedded folders-only browser for the chosen destination node:
    tap into a folder, go up, and "Use this folder" fills the destination text field. The typed
    path field is retained for manual entry.
13. Hermetic tests cover back-route popping, compact-path and size parsing policies, staged
    selection across path/node changes, size-probe caching/cancellation/failure, and folder-picker
    navigation. `./scripts/gate.sh` runs before handoff; hardware-only claims are added as open
    items to `docs/real-node-verification.md`.

## Files touched

- `shared/src/commonMain/kotlin/com/raulshma/grack/GlassrackApp.kt` — one-press back and
  node-picker route replacement.
- `feature/files/.../FilesScreen.kt` — compact header, long press, fixed section, copy dialog.
- `feature/files/.../FilesViewModel.kt` — staged selection, size probe cache, destination listing.
- `feature/files/.../RemoteExplorerPolicy.kt` — labels, size parsing, size-aware sorting.
- `core/ssh/.../HomelabController.kt` — read-only `du` probe command.
- `core/model/.../PreferencesModels.kt` — persisted staged selection fields.
- tests in `shared/src/commonTest`, `feature/files/src/commonTest` and
  `feature/files/src/androidHostTest`.

## Why each decision is safe

- The `du` probe is a shell command with a single `shellQuote`d absolute path and no stdin,
  so it cannot inject a second command or carry credentials. Probes are serialized through one
  consumer with a navigation-settle delay, cached per node/path for 60 s, and cancelled by a
  managed mutation so a slow folder cannot pin the UI or publish a stale result.
- Selection paths are absolute and normalized at staging time; a stale path reaches preflight
  as a normal transfer with its recorded size, never as a path traversal.
- Removing the always-visible path field does not remove arbitrary-path navigation: it moves
  into the reveal panel.
