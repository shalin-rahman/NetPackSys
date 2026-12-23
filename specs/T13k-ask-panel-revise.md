# T13k — Ask panel: verify, then revise

Status: DONE | Depends: T13, T25 | RQ: 1,2 | Size: S

## Goal
The Ask tab uses condition D, so a flagged FACT claim is revised once (user request 2026-12-23; T25 left this open).

## Contract
- `AskPresenter` asks with `D_REVISED` and shows a note listing what was flagged in the first answer.
- A failed or unreadable revision keeps the first answer and says so.

## Handoff
- 2026-12-23: done. ui-fx `clean verify` passes (220 tests). Always on, no toggle; an extra call only when a FACT claim is
  flagged. Not checked by eye in a running app.
