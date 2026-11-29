# Glassrack

Glassrack is a homelab control app. This glossary names the concepts shared by its operations, confirmations and audit record.

## Language

**Node**:
A machine in the homelab that Glassrack observes and controls.
_Avoid_: machine, host, server

**Audit ledger**:
The tamper-evident record of every **Audited operation** and every refused **Destructive action**.
_Avoid_: audit log, history, trail

**Operation intent**:
A request to change the state of a **Node**, before it is gated or resolved into a command.
_Avoid_: action request, pending action, mutation request

**Destructive action**:
An **Operation intent** that changes a **Node** and therefore requires confirmation and an **Audit ledger** entry.
_Avoid_: mutation, write, unsafe action

**Confirmation level**:
The strength of confirmation a **Destructive action** requires before it may run: none, dialog, hold-to-confirm or biometric.
_Avoid_: gate mode, auth level, prompt type

**Resolved command**:
The exact command an **Operation intent** would run, shared by its confirmation, its **Audit ledger** entry and its execution.
_Avoid_: command preview, preview string, command builder

**Audited operation**:
The execution of a **Destructive action** together with the honest record of what it did.
_Avoid_: exec, action invocation, run

**Operation receipt**:
The account of an **Audited operation** that carries its real outcome and real duration.
_Avoid_: exec result, feedback, status

**Session target**:
One terminal session on a **Node**, identified by its server and tab, so a notification can return to exactly that session.
_Avoid_: notification target, session name
