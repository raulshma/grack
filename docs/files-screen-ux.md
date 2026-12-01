# Files screen UX enhancements

Agreed design for the Files screen improvements of 2026-11-30. This is the plan the
implementation follows; deviations are called out below, not made silently.

## Agreed decisions

### Navigation and path

1. **Back exits Files in one press.** System Back and the in-app Back both leave the Files
   destination from any folder depth. The text editor's existing `BackHandler` still takes
   precedence and closes the editor (asking to discard dirty text first).
2. **Compact path header.** The full breadcrumb chain and the always-visible absolute-path
   field are replaced by one line: folder icon, current folder name, an up arrow to the parent,
   and one icon button that expands an inline panel. The panel contains the absolute remote path
   as selectable text and the existing editable path field + Go, so arbitrary-path navigation
   remains available but is hidden by default.

### Row interactions and selection

3. **Long press opens the options sheet** on every row (files and folders), using the same
   `FileActionsOverflow` sheet as the 48 dp overflow icon, which stays for discoverability and
   keyboard access. Folders keep their reduced action set: node-copy selection remains a files-only
   action because node-to-node directory copy is not implemented.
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
7. **Compact, contrast-correct selection section.** One dense row with an explicit selection
   icon, a `N selected` label, compact icon actions (Clear, Rename, Move, Delete) and the copy CTA.
   Container/text/button colors use explicit Material 3 roles (`surfaceContainerHigh`,
   `onSurface`, `onSurfaceVariant`, `primary`/`onPrimary` for the CTA); error actions use the
   theme's `error` role. No default-content color is left implicit.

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
