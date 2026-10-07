# ADR-011: String-Token Writes, Read-Back After Writes, and Diagnostic Logging

## Status

> Accepted

## Context

A forum report (2026-10-06) on a heat pump showed three problems on the `gateway`/`heatpump` things:

1. Activating "extra hot water" in the vendor app changes the openHAB Item (`dhw-charge`), but
   switching the Item ON in openHAB does nothing on the pump and the Item falls back to OFF after a
   few seconds.
1. `outdoor-temperature` and `away-mode-enabled` (gateway) stay `NULL` although the same values
   exist in the vendor app.
1. `energy-monitoring-compressor` / `energy-monitoring-eheater` were proposed for a pump that has no
   electric heater.

Analysis of problem 1: `dhwCircuits/{id}/charge` is a `"stringValue"` resource reporting
`"start"`/`"stop"` (ADR-008), and the reference implementation writes exactly those strings
(`switch.py`: `on_value="start"`, `off_value="stop"`; `reduceTempOnAlarm` uses `"on"`/`"off"`).
`CommandWriters.onOff` wrote a JSON boolean instead, which the pump ignores. The next poll reads
`"stop"` again, so the Item snaps back. In addition, `ResourcePollingSupport.handleCommand` pushed
the whole Thing `OFFLINE` on any failed write although the regular poll owns the Thing status.

Problem 2 is `UnDefType.NULL`, which the poll reports only when the HTTP call succeeded but the
resource envelope has no `value`. The real envelope shape is unknown, so a fix needs data first.

## Decision

1. Add `CommandWriters.onOffTokens(onToken, offToken)`. `dhw-charge` writes `"start"`/`"stop"`,
   `dhw-reduce-temp-on-alarm` writes `"on"`/`"off"`. `CommandWriters.onOff` (JSON boolean) stays for
   the channels whose write shape is not yet confirmed (away mode, silent mode, pool, PV, zone child
   lock) - see `docs/OPEN-QUESTIONS.md`.
1. After every write - successful or not - `ResourcePollingSupport` schedules a read-back poll after
   2 s and after 10 s, so the Item shows the real state quickly and slow pumps are covered.
1. A failed write is logged (`WARN`, including HTTP status and written value) but no longer changes
   the Thing status. A rejected token (HTTP 401) still invalidates the token.
1. `poll()` is `synchronized` so a read-back poll never overlaps the regular poll.
1. Developer-mode diagnostics: `PointTApiClient.getResource` logs the raw body at `DEBUG` when the
   envelope has no `value`; `poll()` logs a per-cycle summary (`DEBUG`) and every channel update
   with type, raw value and mapped state (`TRACE`); writes log command, resource path, JSON value and
   the payload variant that was accepted (`DEBUG`); discovery logs every probe result and every
   proposed thing (`DEBUG`).

**Alternatives considered:**

- **Type-aware generic writer** (read the declared type before every PUT). More generic, but costs an
  extra GET per write and still needs per-resource tokens (`start` vs `on`). Rejected.
- **Guessing the outdoor temperature/away mode paths now.** Without a captured response any path
  change would be a guess. Deferred until the raw body from the new diagnostics is available.

## Consequences

### Positive

- Extra hot water and "reduce temperature on alarm" become writable from openHAB.
- A failed write can no longer flip a healthy Thing to `OFFLINE`.
- One `DEBUG` log excerpt is enough to analyze the `NULL` channels.

### Negative

- Each write triggers two extra full polls (all bindings of that Thing). Acceptable for the
  developer phase and a 60 s default refresh interval.
- Away/silent mode writes may still use the wrong value shape until their resources are captured.
