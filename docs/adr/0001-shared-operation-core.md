# Shared operation core for destructive actions

Command resolution lives in `core:ssh` beside the audited-operation module; UI-facing gating lives in a separate `feature:action-gate` module; widgets and terminal notifications consume both rather than reimplementing them. We chose this over a neutral core module for command resolution — five consumers already depend on `core:ssh`, and a new leaf would have forced `shellQuote` and the controller to move or duplicate it — and over putting gating in `core:ssh`, which would make that module own a confirmation dialog and a cancellable biometric job.

Considered options: one shared core for everything (rejected: UI state in `core:ssh`); five independent deepenings (rejected: the same intent and refusal rules would be learned and tested five times). Consequence: previews, BLOCKED entries and execution all cross the same `ResolvedCommand` interface, so a ledger entry can no longer name a command that never runs.
