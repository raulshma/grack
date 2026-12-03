# Real-node verification checklist

Claims from roadmap v5 (`6785f77..7d3d346`) that rest on code reading and hermetic tests only — no physical homelab or Android device was reachable while they were built. Items stay open until confirmed on hardware; strike one (with the date and the node/OS) when verified.

## Update scans (Phase 3B)

- [x] apt / dnf / checkupdates / apk probes and parsers against real distros — 2026-11-27, by running the app's own scripts: Linux Mint 22.2 and Debian 12 (apt: `Listing...` without ` Done`, 44 and 4 real rows, an empty listing after an upgrade), Fedora 45 with dnf5 (rows under an `Upgrades` heading, exit 100 = updates, some rows padded with single spaces, nothing printed and exit 0 when current), Arch Linux with pacman-contrib (`checkupdates` exit 0 = updates, 2 = current, 1 = a real error such as a missing `fakeroot`), Alpine 3.24.4 (`apk version -l '<'` prints an `Installed:/Available:` banner and bare `version-rN` on the available side). Three parser bugs fell out of the real output and are fixed: dnf rows split on aligned columns only, the apk available side was read as `name-version`, and `checkupdates` exit 1 was treated as "up to date". The REAL captures are the fixtures of `OsUpdateScanTest`
- [x] The package-index refresh needs root on apt and apk — 2026-11-27: unprivileged `apt-get update` exits 100 (Debian 12) and `apk update` exits 99 (Alpine 3.24.4), which used to leave a scan silently on a stale index; the refresh now runs over the node's privilege path and a listing without it is reported `STALE`. A refresh that exits 0 is not automatically trusted either: real Debian 12 shows `apt-get update` exiting 0 with `W: Failed to fetch …` / `W: Some index files failed to download` when one repository is unreachable or its TLS chain untrusted — that reads as `STALE — Package index only partly refreshed`. The same day, dnf5 (Fedora 45) turned out to skip a dead repository silently and still exit 0; the listing script now sets `--setopt='*.skip_if_unavailable=False'`, which both dnf5 and dnf 4.14 (Rocky 9) accept, so an unreachable repository fails the listing loudly (dnf4 exit 1 with the reason on stderr, dnf5 exit 1 once the option is set)
- [x] Failure wordings captured from real failure states — 2026-11-27, driving real distros into each state and keeping the node's own words: sudo 1.9.13p3 (no-tty without `-S`: `sudo: a terminal is required to read the password…`; sudoers `requiretty`: `sudo: sorry, you must have a tty to run sudo`; a user outside sudoers: `nosudo is not in the sudoers file.`; sudo not installed: bash `sudo: command not found`, dash `sudo: not found`), apt 2.6.1 (lock really held: `E: Could not get lock /var/lib/apt/lists/lock. It is held by process 2655 (perl)` / `E: Unable to acquire the dpkg frontend lock …, is another process using it?`; unsigned repository: `NO_PUBKEY …` / `is not signed`, exit 100; removed release: `does not have a Release file`, exit 100), dnf 4.14 apply under a really held rpm lock (`RPM: error: can't create transaction lock …` — dnf5's apply has no lock wording at all, only `Transaction failed: Rpm transaction failed.`), pacman apply under a really held db lock (`error: failed to init transaction (unable to lock database)`), apk (`WARNING: updating and opening …: DNS lookup error`, exit 2, unreachable; `ERROR: Unable to lock database: Permission denied`, exit 99, unprivileged), Arch (`==> ERROR: Cannot fetch updates`, exit 1, unreachable mirror; `Cannot find the fakeroot binary`, exit 1). All live as REAL fixtures in `OsUpdateScanTest`
- [x] Reboot-recommendation probe output — 2026-11-27: `REBOOT_REQUIRED=0` and `=1` (with `/var/run/reboot-required` present) + `__NR_EXIT__=skip` captured on Debian 12; the script's shape confirmed on Fedora 45, Rocky 9.9 and Arch (none of which ships `needs-restarting` — the probe reports "skip"). The `needs-restarting -r` exit-1 branch itself stays unverified
- [x] apt apply against a really held dpkg lock — 2026-11-27, Debian 12, a real fcntl holder on `/var/lib/dpkg/lock-frontend`: `DPkg::Lock::Timeout` makes apt wait (`Waiting for cache lock: … held by process NNN (perl)...` on stdout, repeatedly) and it completes once the holder exits; an exhausted budget fails with exit 100, the holder named on stdout and `E: Unable to acquire the dpkg frontend lock …` on stderr — the failure diagnosis names the holder from either stream
- [x] On-device scan + apply end to end from the Android transport — 2026-11-27, the app itself on a POCO F1 (LineageOS, wireless adb) over WiFi against a Debian 12 sshd node: TOFU fingerprint dialog, password auth, both sudo paths (a passwordless-sudo user and a sudo-password user via `sudo -S -p ''` with the login password read from the vault), the Rack updates card ("1 OS · 0 containers"), the pending-updates sheet with the package row, hold-to-confirm applies (real apt transactions, verified in the node's dpkg database) and the audit ledger entries for scan, apply and a refused hold (BLOCKED · 0ms), chain verified. Two notes from the same session: the scan ledger encodes its outcome as exit 0 / −1 by construction (SUCCESS → 0, anything else −1), so "EXIT -1" on a scan entry means "not fully successful" — read the snippet for why, it is not a transport failure; and two node entries pointing at one machine contend for the apt lists lock (`DPkg::Lock::Timeout` covers dpkg locks only — a contended lists lock fails fast, exit 100), which demotes that scan to STALE with the diagnosis; distinct real nodes do not contend
- [ ] KNOWN LIMITATION (tool behaviour, no app-side fix): Arch `checkupdates` under a held pacman db lock exits 2 with no output — indistinguishable from "up to date" (the apply path does name the lock). Conversely a held rpm lock does not block `dnf check-update` at all — it is read-only; the lock bites on apply only
- [ ] Privileged OS apply on a real apt node: conffile conflicts under `--force-confdef --force-confold`, and it never reboots — the apply command itself ran to exit 0 as an unprivileged user through `sudo -n` on a Debian 12 container (four packages upgraded, no reboot); the lock-timeout behaviour was verified 2026-11-27 against a real lock; conffile conflicts were not exercised
- [x] buildx index-digest comparison: match / mismatch verdicts on the classic store — 2026-11-27, Docker Engine 29.10 with the `overlay2` store: a local `RepoDigests` equal to the registry's index digest reads `UP_TO_DATE` (`linuxserver/radarr`, `jellyfin/jellyfin`), a different one `UPDATE_AVAILABLE` (`lscr.io/linuxserver/lidarr:latest`); a Docker Hub `429` (anonymous pull budget spent) and a gcr.io token refusal leave the image `UNKNOWN` with the registry's words in the report. The batch script ran under bash, dash and sh with identical records; 25 references took about 27 s in waves of six, against 88 s sequentially
- [x] `manifest inspect -v` fallback interpretation — 2026-11-27, same host: the full image ids of current images appear verbatim as remote config digests (`linuxserver/radarr`, `jellyfin/jellyfin`), an outdated image's does not (`lidarr`), and a refused lookup exits 1 with no output at all, so a partial list cannot be read as "update available". Found on the way: the default `docker images` listing prints 12-character ids, which can never equal a 64-hex digest — the scan now lists with `--no-trunc` and refuses to decide on a truncated id
- [ ] PINNED / LOCAL verdicts on the classic store — the host used above had no digest-pinned container and no locally built image behind a running container

## SSH transport (Phases 1A/1B/2)

- [ ] Host key: TOFU accepted and persisted on first connect; a changed key rejected before any auth data is sent
- [x] Privileged sudo flows against a real sshd — 2026-11-27, Debian 12 container running sshd, driven with the app's own JSch exec and stream logic replayed from the JVM: a genuinely passwordless user succeeds in every privilege mode (root, `sudo -n`, `sudo -S -p ''`), `sudo -S -p ''` with a wrong password prints `Sorry, try again.` / `sudo: no password was provided` / `sudo: 1 incorrect password attempt` and never echoes what it read, and `sudo -n` without the right prints `sudo: a password is required`. Extended the same day with the remaining sudoers states, each captured from that real state: sudoers `requiretty` (`sudo: sorry, you must have a tty to run sudo`), `sudo` without `-S` and without a terminal (`sudo: a terminal is required to read the password…`), a user outside sudoers (`nosudo is not in the sudoers file.`), and sudo not installed (bash `sudo: command not found`, dash `sudo: not found`, exit 127). The failure diagnosis and the scan's STALE reason are worded against that output. The probe cache is keyed by node and login user, so a node whose SSH user changes is probed again
- [ ] The same flows from the Android app's own transport on a phone, against the user's Raspberry Pi and Mint nodes — the phone side itself is confirmed (see the on-device scan + apply item above); what stays open is the user's actual Pi and Mint hardware
- [ ] Two unreachable nodes must not push a healthy node behind them to OFFLINE (per-server connect mutex, ~16 s worst-case hold)
- [ ] Test SSH with transient credentials writes nothing to the vault

## Files (Phase 6)

- [ ] Live JSch binary transfer: progress ticks, cancel mid-read, `.bak` abort on overwrite
- [ ] FileKit dialogs through ContentResolver (SAF) on device
- [ ] Node↔node copy: app-mediated two-session stream, target-side atomic rename and `.bak`, one honest audit receipt — implemented hermetically; still needs a real two-node pass for progress, mid-copy cancel/temp cleanup, and rename behaviour

## Terminal (Phases 1C/7)

- [ ] OSC-1337 cursor enforcement observed in a live session (compiles; unobservable hermetically)
- [ ] Reconnect under real network loss (airplane mode): 3-attempt backoff, banner, recovery
- [ ] Foreground service reports `connectedDevice` in `dumpsys`, and `onTimeout` notifies cleanly

## On-device UX (Phases 5/8)

- [x] Header collapse: fling feel and spring settle — 2026-12-02, POCO F1 (LineageOS) on the final debug build: the hero collapsed on an upward swipe and expanded again from a downward swipe at the top, pills stayed tappable in both states, and no clipped content appeared. The earlier failure was pinned hermetically by `CollapsingDetailHeaderTest`. TalkBack and a true fling's spring settle were not separately measured
- [ ] TalkBack across the collapsing header, compact row and pinned pills
- [ ] Tablet re-measure on rotation/resize (840/780 dp breakpoints)
- [ ] Widget destructive tap deep-links into node detail with the action staged; confirming audits the execution, dismissing audits `BLOCKED`

## App-level

- [ ] Android device: self-update install completes with Kairn 0.2.1's mutable status receiver — 0.2.0's immutable `PendingIntent` made `PackageInstaller.commit()` fail with "The commit() status receiver should come from a mutable PendingIntent" after download and unknown-sources approval
- [ ] `adb install -r` over a v1 database: nodes, snippets, tunnels and the audit hash chain intact (schema v2 migration)
- [ ] POST_NOTIFICATIONS runtime prompt on first launch (Android 13+), once per install
- [ ] Notification taps deep-link to the right node and screen

## QoL enhancement pass (2026-11-29)

- [ ] Android device + node: Files screen remote folder-create, delete and rename/move end to end — implemented hermetically (`FilesViewModelManageTest` pins the gate flow, the per-path receipts and BLOCKED refusals; `RemoteDirectoryCommandTest` is a SYNTHETIC fixture for the `mkdir -p` command text until a real node confirms it). The real pass must confirm: the executed `mkdir -p <quoted-path>` on the user's nodes, recursive SFTP directory delete (children first, then rmdir) on a non-empty folder, and JSch rename behaviour when the move target already exists (previous target kept at `.bak`)
- [ ] Android device: Back ordering, dirty-editor discard, rotation/process-death restoration, and deleted-node deep-link recovery
- [ ] Android device: biometric lock/confirmation fails closed when authenticator hardware is unavailable, cancelled, or denied
- [ ] Android device: TalkBack labels/focus order, 200% font reflow, reduced motion, and 780/840 dp tablet resize across core screens
- [ ] Android device + node: Poll Now partial/all-node failures, Unknown versus Stale telemetry, pinned-container last-good retention, and safe retry
- [ ] Android device + node: terminal intent/history review staging, PTY resize across reconnect, failed reattach recovery, and foreground-service lifecycle
- [ ] Android device: per-widget node selection, Quick Settings Wake target chooser, stale/deleted widget targets, and destructive-widget BLOCKED audits
- [ ] Android device: alert/lost-session notification taps route to the affected node/tab; notification denial remains recoverable
- [ ] Android device: backup restore preview/confirmation, preference replacement/merge explanation, and malformed-preference recovery
- [ ] iOS simulator/device: unsupported SSH/file/transfer/tunnel operations are explicitly unavailable and never render as empty/no-op success (simulator compilation is not device verification)

## QoL enhancement pass II (2026-11-29)

- [ ] Android device: pull-to-refresh gesture on Overview, the Servers inventory and Files — spinner ties to the real poll/listing state and ends with it, and the gesture does not fight the collapsing detail header or file-list scrollback
- [ ] Android device + node: Node detail History section live-updates at the configured poll cadence; range pills re-anchor correctly; the 7-day range shows only what `metric_samples` retention holds (24 h today)
- [ ] Android device: inventory sort pills persist across process death, and row sparklines render from real poll history without disturbing TalkBack focus order
- [ ] Android device: terminal pinch-to-zoom changes font size without breaking scrollback drag/fling, and the committed size round-trips through Settings and encrypted backup
- [ ] Android device + node: session log capture produces a readable transcript of a real session (ANSI stripped) and exports via the SAF saver; sudo password never appears in the export

## Obsidian / OLED appearance (2026-11-29)

Hermetic coverage asserts the pure-black ramp, the dark-mode gate and the mode flip, but no OLED panel was available to confirm the visual result or power behaviour.

- [x] Android OLED device: root and cards read as true black (`#000000`), hairline borders keep same-tone cards legible, and stacked surfaces step to near-black only where needed — 2026-12-02, POCO F1 with Obsidian selected: root true black, cards near-black with hairline borders, accent hero stays dark teal
- [x] Android OLED device: selecting Obsidian switches to Dark immediately; choosing Light afterwards shows the inline hint and leaves the theme inert until Dark is restored — 2026-12-02, POCO F1: hint read "Obsidian needs Dark mode to take effect. Switch Theme Mode above to Dark, or use System while your device is in dark mode."
- [ ] Android OLED device: widgets refresh to pure black on theme change, and the terminal honours the pure-black preset when "Follow App Theme" is selected while an explicit preset still wins
- [ ] iOS device: preferred color scheme and status bar follow the in-app dark mode when Obsidian is selected

Known feature deferrals (not verification items) live in the v0.0.2 release notes: SOCKS5 dynamic forwarding (JSch exposes no API) and the Podman update scan (a Podman node now reports every container as undetermined, with that reason, instead of a bare count).

## QoL & value improvement plan (2026-11-30)

All nine increments are implemented and pinned by host/Robolectric tests plus `./scripts/gate.sh`.
Every fixture that scripts SSH, SFTP or terminal behaviour below is SYNTHETIC: it verifies state
transitions and audit honesty only, never real-node behaviour. No physical node or Android device
was available for this pass; the items below stay open.

- [ ] Android device + two nodes: transfer preflight lists occupied destinations, collisions skip by default, explicit overwrite creates `<target>.bak`, partial batches keep going, and receipts/retry survive node changes (hermetic fixtures: `FilesViewModelTransferTest`, `FileTransferPolicyTest`)
- [ ] Android device + node: freshness labels (Live/Cached/Stale/Offline/Paused), cold-start cache restoration, ticker advancement without navigation, and targeted Poll/Reconnect (`NodeFreshnessPolicyTest`, `HomelabControllerFreshnessTest` are SYNTHETIC)
- [ ] Android device: node action launcher keeps context across Files/SSH/Updates/Audit navigation and restores the previous detail tab; missing nodes show the unavailable state (`NodeActionsSheetTest`)
- [ ] Android device + nodes: runbook preview is immutable during execution, bounded concurrency works, Cancel remaining and Retry failures only behave honestly, and biometric/Safe Mode gating cannot be bypassed (`RunbookExecutionTest` uses a SYNTHETIC transport)
- [ ] Android device: inventory endpoint search (fallback/jump), AND filters, saved views/pins across process death and backup round-trip, and per-node bulk receipts (`InventoryTriagePolicyTest`, `ServersViewModelPollAllTest`)
- [ ] Android device + node: post-restore credential repair checklist, transient Test writes nothing, and readiness recomputes after Save/key import (`CredentialReadinessTest`)
- [ ] Android device + node: post-update maintenance survives process death/partial scans, completes only on fresh health plus rescan, and persistence failures are visible (`PostUpdateMaintenanceTest`, `HomelabControllerFreshnessTest`)
- [ ] Android device: tunnel duplicate-port preflight, active endpoint edit restriction, and global Active/Saved Tunnels start/stop/copy (`TunnelEditPolicyTest`)
- [ ] Android device: TalkBack order, 200% font reflow, reduced motion and phone-width layouts across the new sheets (`NodeActionsSheetTest` covers large-font targets hermetically)

## Enhancement pass III (2026-11-30)

Pure policies, state plumbing and audit honesty are pinned hermetically and gated; every
fixture that scripts SSH/SFTP/terminal behaviour is SYNTHETIC. The following need a device
and/or real nodes.

- [ ] Android device: the audit outcome chips and newest/oldest toggle keep TalkBack order, and an outcome-scoped current-view export states that outcome in its header
- [ ] Android device: container sort menu, Files dotfile toggle and per-node browser state (search/sort/hidden) survive rotation and process death on a real build
- [ ] Android device + node: the cluster pulse freshness line reports real STALE/CACHED/PAUSED/UNKNOWN states at the configured poll cadence
- [ ] Android device: process sort direction, service state filter and persisted inventory sort direction round-trip through a real process death and encrypted backup
- [ ] Android device: runbook-library search and command-history search keep 200% font reflow and reduced-motion behaviour readable in the sheets

## Files screen UX enhancements (2026-11-30)

Hermetic coverage exists for the state transitions and policies; the items below need a real
device and real nodes. The `du -sk` command and its output parsing are SYNTHETIC until a real
node confirms them.

- [ ] Android device: one-press Back leaves Files from a nested directory, and the editor's Back still asks to discard dirty text first
- [ ] Android device + node: compact path header's reveal panel shows the full path, path field navigation still works, and the up arrow reaches the parent
- [ ] Android device: long press on files and folders opens the options sheet; the overflow icon still works and TalkBack announces both triggers
- [ ] Android device: staged selection survives rotation, process death and node switches; "Copy here" targets the displayed directory on the new node; Clear/leave/dropped-node reset it
- [ ] Android device + node(s): `du -sk -- '<path>'` returns oneKiB figure on the user's distros (including paths with spaces/quotes), and folder rows show the expected on-disk size in a large tree without delaying navigation; permission denials and missing `du` degrade to `—` without blocking browsing. The old `find … | wc -l` count probe was removed for performance (2026-12-01), so the descendant count is no longer exercised on hardware. Partial pass 2026-12-02, POCO F1 + Debian 12 SSH test container: ordinary folder names reported real sizes (`boot` 4 KiB, `home` 36 KiB, `etc` `size unavailable…`) and browsing stayed fast; paths with spaces/quotes and permission denials remain open
- [ ] Android device: fixed selection section remains readable at 200% font and in all three themes, with the primary CTA and destructive icon meeting contrast expectations
- [ ] Android device + node: destination folder browser lists directories on a real node, "Use this folder" fills the typed path, and the typed path still works for manual entry

## Enhancement pass IV (2026-11-30)

All nine feature modules gained hermetic, testable correctness fixes (see
`docs/enhancement-pass-iv.md`). No physical node or Android device was available for this
pass, so the device/node-facing edges below stay open.

- [ ] Android device: leaving Overview with a tile confirmation open writes exactly one BLOCKED entry and clears the retry spinner; the audit "View audit" link never points at a refused row after 60 s
- [ ] Android device: saved inventory views restore the visible search text and tag pill, and "Clear Filters" clears health/freshness/update chips as well on a real build
- [ ] Android device + node: creating two tunnels on different nodes with the same local port is refused on device, and the active-forward collision preflight holds
- [ ] Android device + node: a malformed Wake-on-LAN MAC is rejected in the editor and the Wake action is unavailable for a stored invalid MAC
- [ ] Android device: missing telemetry reads `—` rather than 0% on an OLED build, and NET_THROUGHPUT / LOAD_AVG tiles show both directions and all three windows
- [ ] Android device: process/systemd sheets still show the refreshed PID/state, transitional units offer the correct Stop/Start pill, and the journal for one node never appears under another
- [ ] Android device + node(s): container Stacks-only filter, image search and the invalid-regex log notice behave on a real node; follow-log truncation starts on a whole line
- [ ] Android device + node: canonical-path refusals for delete/rename/move reach the UI as "Skipped N invalid path(s)" without an audit entry; bulk Retry leaves declined/cancelled receipts alone
- [ ] Android device: runbook Execute becomes enabled as variables are typed, Cancel remaining settles the sheet, and the terminal snippet/parameter dialog never sends an unresolved `{{placeholder}}`
- [ ] Android device: a tab disconnecting while a broadcast confirmation is open reports the skipped target, and a 2→1→2 pinch changes font size once without a zoom spike

## Enhanced Updates pass (2026-12-03)

Hermetic tests pin per-node update configuration, node participation toggles, batch action targeting/concurrency, batch WorkManager scheduling, and live + persisted scan/update log streaming. The items below stay open until confirmed on a physical Android device and real nodes.

- [ ] Real Debian / RHEL / Arch / Alpine nodes: package-excluded OS apply commands (`apt-get ... install --only-upgrade <pkgs>` on Debian, `dnf -y upgrade --exclude=<pkgs>` on RHEL, `pacman -Syu --noconfirm --ignore <pkgs>` on Arch, `apk add --upgrade <pkgs>` on Alpine) are SYNTHETIC until confirmed on hardware against real package exclusions
- [ ] Android device + nodes: Updates sheet tabs (`Pending`, `Nodes`, `Batch`, `Logs`), per-node exclusion/participation toggles, and live log streaming (`Follow live`, search, FileKit `.log` export) end to end
- [ ] Android device + nodes: scheduled `UPDATE_BATCH` WorkManager runs (Interval, Daily, Weekly) execute unattended, post `AutoUpdateNotifier` batch notifications, and persist complete logs to `update_logs` (schema v2 -> v3 migration)
