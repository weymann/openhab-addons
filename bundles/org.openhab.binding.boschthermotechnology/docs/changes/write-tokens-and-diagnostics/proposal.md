# Proposal: String-Token Writes, Read-Back, Diagnostics, Probe-Based Energy Discovery

## Intent

Fix the write path for string-valued on/off resources (extra hot water), stop failed writes from
taking a Thing offline, make the `NULL` outdoor-temperature/away-mode problem analyzable, and stop
proposing energy-monitoring things the gateway cannot serve. See ADR-011 and ADR-012.

## Scope

In scope:

- `CommandWriters.onOffTokens`; `dhw-charge` (`start`/`stop`) and `dhw-reduce-temp-on-alarm`
  (`on`/`off`) use it.
- `ResourcePollingSupport`: read-back polls 2 s and 10 s after every write, no status change on a
  failed write, `synchronized` poll, additional `DEBUG`/`TRACE` logging.
- `PointTApiClient`: raw-body `DEBUG` log for envelopes without `value`, payload-variant logging on
  writes.
- `ChildThingDiscoveryService`: probe-based proposal of compressor/e-heater things; more logging.
- `SystemTypeDetector`: log the raw values it could not match.

Out of scope (blocked on captured gateway data, see `docs/OPEN-QUESTIONS.md`): changing the
outdoor-temperature/away-mode paths, and the write value shape of away mode and silent mode.

## Open Questions

- What does the raw body of `system/sensors/temperatures/outdoor_t1` and `system/awayMode/enabled`
  look like on a heat pump?
- Does an absent electric heater answer HTTP 404, 403 or something else on its recording path?
