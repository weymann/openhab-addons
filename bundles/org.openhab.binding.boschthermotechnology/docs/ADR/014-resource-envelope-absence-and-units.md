# ADR-014: Resource Envelope, Resource Absence and Gateway-Declared Units

## Status

> Accepted

## Context

A `TRACE` capture of 2026-10-09 (K40 gateway, `heatpump_single`) settled several shapes that ADR-008
and ADR-013 had assumed, and exposed four channel defects:

1. List resources do not carry `references`. The capture shows
   `/holidayMode/activeModes` answering `{"type":"arrayData","allowedValues":["","hm1",...],"values":[""]}`
   and `/notifications` answering `{"type":"errorList","values":[]}`. `ResourceDto` does not model
   `values` at all and `ResourcePollingSupport.poll()` falls back from `value` to `references` only, so
   both channels were published as `NULL` although the gateway answered 200 - `hasEntries`/
   `entryCount` (ADR-013) were never called. `docs/OPEN-QUESTIONS.md` had already flagged the list
   shape as assumed.
1. `/heatSources/workingTime/totalSystem` answers `unitOfMeasure:"s"` with `value:637131`, but
   `StateMappers.hours` attached hours to the raw number: the channel showed `637131 h` instead of
   approximately `177 h`. No mapper used `unitOfMeasure`, and the channel types in `thing-types.xml`
   carried a TODO asking for exactly this confirmation.
1. `/heatingCircuits/hc1/boostTemperature` and `/heatSources/chStatus` answer HTTP 404 in every single
   poll cycle - `boostTemperature` also while the boost was running, when its neighbour
   `boostRemainingTime` answered 200. Their channels are created unconditionally, and the generic
   per-binding failure path turned that 404 into `UNDEF` forever, counted it as a failed binding and
   wrote a `DEBUG` "Poll failed" line every 60 s.
1. Boost duration and remaining time are numeric resources with `unitOfMeasure` `hours` and `mins`,
   published as unit-less `Number` channels, so `1` (hours) and `60` (minutes) looked like the same
   quantity.

The distinction that was missing in (3) is that HTTP 404 is a definitive answer from the gateway -
"this resource does not exist here" - not a transient failure. `PointTApiClient.tryGetResource()`
already models exactly that for discovery, but polling did not use it.

## Decision

1. `ResourceDto` models `values` and `unitOfMeasure`. `ResourcePollingSupport.poll()` resolves the
   effective payload as `value` -> `references` -> `values`; `NULL` is reported only when none of the
   three is present.
1. `StateMappers.hasEntries`/`entryCount` read all three list shapes and ignore blank entries - the
   gateway pads `values` with `""` when nothing is active, so counting raw entries would report an
   inactive holiday mode as active.
1. `ResourceValue` carries the gateway-declared `unitOfMeasure`. `StateMappers.durationAs(Unit)`
   converts a declared time unit (`s`, `mins`, `hours`) into the unit the channel publishes and
   reports `UNDEF` for a missing or unknown unit, following the ADR-013 convention of making a wrong
   assumption visible instead of silently wrong. `CommandWriters.numberIn(Unit)` is the write-side
   counterpart: an incoming quantity is converted into the resource's unit, a plain number is written
   as-is.
1. Polling fetches through `tryGetResource()`. An answered 404 sets the channel to `UNDEF`, does not
   contribute a failure message, and counts as "the gateway responded" for the Thing status.
   `ChannelResourceBinding.asOptional()` declares a resource that legitimately disappears between
   cycles (`boostRemainingTime` only exists while the boost runs); such a resource keeps being polled
   after a 404.
1. A resource that is not optional and answers 404 in `ABSENT_CYCLES_BEFORE_UNSUPPORTED` (3)
   consecutive cycles is treated as unsupported by this gateway: it is no longer fetched, its channel
   stays `UNDEF`, and the decision is logged once at `INFO` with the resource path. Any successful
   fetch resets the counter. The threshold exists because the same capture contains a five-minute
   HTTP 504 storm - a flaky cloud answer must not disable a working channel until the next Thing
   restart.
1. A command for a channel whose resource is known to be unsupported is ignored with a `DEBUG` line
   instead of producing a failed write.
1. `silent-mode-enabled` reads `auto` as ON. Its resource declares `type:"stringValue"` with
   `allowedValues:["off","auto","on"]`; a `Switch` cannot express three states, and treating `auto` as
   OFF (as `StateMappers.onOff` did) reports an active noise-reduction mode as inactive.

**Alternatives considered:**

- **Probe every channel's resource once at discovery and drop the channels the gateway does not
  have.** Better UX (no dead channels, no wasted requests), but it cannot distinguish a permanently
  absent resource from a dynamically absent one: an idle gateway answers 404 for `boostRemainingTime`,
  so probing at discovery would remove a working channel. Deferred until the discovery step can probe
  per-resource with a declared expectation.
- **Keep using `getResource()` and inspect the caught exception's HTTP status in `poll()`.** No test
  churn, but it duplicates the 404 classification that `tryGetResource()` already owns, in a second
  place that can drift.
- **Stop polling after the first 404.** Reacts faster to an unsupported resource but disables a
  channel on a single flaky answer; the observed 504 storm makes that unacceptable.
- **Hardcode the seconds-to-hours conversion for the working time only.** Fixes the visible number but
  leaves the same defect for every future time resource; the gateway declares the unit, so it should be
  used.

## Consequences

### Positive

- `holiday-mode-active` and `notifications-active` carry real states instead of `NULL`.
- `working-time-total-system` shows the value the gateway means, and time channels carry units
  (`Number:Time`), so `1 h` and `60 min` are comparable.
- A resource the gateway does not have no longer produces a failed-binding line every cycle, no longer
  counts against the Thing status and stops consuming a request per cycle.
- An answered 404 no longer risks pushing a reachable Thing `OFFLINE`.

### Negative

- Changing `heating-boost-duration`, `heating-boost-remaining-time` and
  `heat-source-working-time-total-system` from `Number` to `Number:Time` breaks existing Item links
  for those three channels, the same class of consequence as ADR-013.
- A resource that answers 404 three times because of a flaky cloud reply is not polled again until the
  Thing is re-initialized (the 504 storm in the same capture used a different status, so it does not
  trigger this path).
- `silent mode = auto` is no longer distinguishable from `on` in openHAB, and the channel still writes
  a JSON boolean whose acceptance by the gateway is unconfirmed.

### Open Questions

- Which resource reports the central-heating status on a `heatpump_single`, and does
  `/heatSources/hs1/chStatus` exist? `heatSources/chStatus` answers 404 on this gateway even while the
  heating runs, so the channel stays `UNDEF` (and is logged once as unsupported) until a capture shows
  the real path.
- Does `/dhwCircuits/dhw1/chargeRemainingTime` exist while a DHW single charge runs? The binding never
  requested it, and a discovery probe cannot decide it - see the alternative above.
- Does `silent-mode-enabled` accept a JSON boolean write, or does it expect `"on"`/`"off"` strings
  like `away-mode-enabled` (ADR-011)?
