# ADR-012: Heat-Pump Energy-Monitoring Things Proposed Only If Their Recording Resource Answers

## Status

> Accepted

## Context

ADR-010 gates energy-monitoring discovery by system type and proposes both
`energy-monitoring-compressor` and `energy-monitoring-eheater` for every heat-pump system. A heat
pump without an electric heater (reported 2026-10-06) still got an `energy-monitoring-eheater`
proposal, although it can never deliver data.

## Decision

For `SystemType.HEAT_PUMP`, `ChildThingDiscoveryService` probes the resource each thing polls first
(`ENERGY_COMPRESSOR_TOTAL_POWER`, `ENERGY_EHEATER_TOTAL_POWER`) and proposes the thing only if the
probe answers with a 2xx response. HTTP 404, HTTP 403 (ADR-009, permission gap) and any other
non-token failure mean "not proposed" and do not abort the rest of the scan. Only a rejected access
token (HTTP 401) propagates, like every other probe. The system-type gating of ADR-010 stays in
place; this ADR only narrows it.

**Alternatives considered:**

- **Propose by system type only (ADR-010 as is).** Simple, but proposes things that cannot work.
- **Require a non-null `value` in the probe response.** Would wrongly exclude resources that
  answer with a time-series shape (still unconfirmed, see `docs/OPEN-QUESTIONS.md`). Rejected.

## Consequences

### Positive

- No dead energy-monitoring things for heat pumps without an electric heater or compressor
  recordings.

### Negative

- A transient failure during the scan means the thing is not proposed until the next scan (scans run
  on every bridge transition to `ONLINE` and can be triggered manually).
- Absence is inferred from non-2xx answers; whether a missing e-heater really answers 404 is still
  unverified - the new `DEBUG` probe logs show the actual status.

---

_Amends ADR-010. See `docs/changes/write-tokens-and-diagnostics/`._
