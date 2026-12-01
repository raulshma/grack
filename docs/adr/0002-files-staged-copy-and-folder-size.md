# ADR 0002 — Files staged copy state and folder size probe

## Status

Accepted, 2026-11-30.

## Context

The Files screen previously held node-copy selection in composable local state and cleared it on
every path or node change. Folder rows displayed the SFTP `attrs.size` of a directory (typically
4096 bytes), which is not the folder's size. The requested UX needs selection to survive node
switches and process death, and needs an accurate, performant folder size.

## Decision

1. Node-copy selection moves into `FilesViewModel` as app-scoped state, persisted in the
   DataStore-backed `UserPreferences`. The interview chose `SavedStateHandle`, but the Files
   ViewModel is an app-scoped Koin `single` and `feature:files` has no commonMain saved-state
   dependency; DataStore is the KMP-safe equivalent and survives process death.
2. Folder size is read with a read-only `du -sk -- '<quoted absolute path>'` probe through
   `SshSessionClient.execute`, wrapped by `HomelabController`. One command per folder, cached
   per node/path for 60 s, queued through a single consumer after a short navigation settle, and
   invalidated only by real managed mutations. Because the probe has no side effects, it writes
   no audit ledger entry.

   Amendment (2026-12-01, performance): the original design ran up to four probes at once, each
   walking the tree twice (`du` plus `find … | wc -l`), and wiped the cache on every navigation.
   On a large tree that starved the SFTP listing navigation depends on. The count probe was
   dropped, probes are serialized/debounced, and the cache survives navigation behind a TTL.
   `parseRemoteFolderSize` still accepts a legacy count marker so old captures stay readable.
3. The original command output carried an item count from a follow-up `find … | wc -l`; it no
   longer does (see the amendment above). If a captured response carries that marker the count
   is still shown; otherwise the row shows just the on-disk size.

## Consequences

- A node without a POSIX `du` (or with no permission to walk a subtree) shows `—` rather than a
  fabricated number; browsing continues.
- `du -sk` reports allocated blocks. The UI says "on disk", not "bytes of file contents".
- A size can be up to one TTL (60 s) stale after an out-of-app change to a folder; a mutation
  made through the app invalidates immediately. Browsing never waits on size probes.
- Persisted staged selection is deliberately cleared when leaving Files, on completed copy, on
  Clear, or when the source node disappears — no stale selection accumulates across sessions.
- The probe command and its output parsing are synthetic fixtures until confirmed on real nodes;
  that open item lives in `docs/real-node-verification.md`.
