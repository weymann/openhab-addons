# Proposal: Resource Envelope (`values`), Missing Resources and Gateway-Declared Units

## Intent

The `TRACE` capture of 2026-10-09 (K40, `heatpump_single`) shows four channel defects that all come
from the same root cause family - the binding models only part of the PointT resource envelope and
treats every answer that is not HTTP 200 as a failure:

- `holiday-mode-active` and `notifications#active` stay `NULL` although the gateway answers 200 with
  the data: list resources carry `values`, which `ResourceDto` does not model (ADR-013 assumed
  `references`).
- `boost-temperature` and `ch-status` stay `UNDEF` although the gateway answers 404 in every cycle:
  a resource the gateway does not have is reported like a transient failure, forever.
- `heat-source-working-time-total-system` is off by a factor of 3600: the gateway declares
  `unitOfMeasure:"s"`, the mapper assumes hours.
- Boost duration/remaining time are published as unit-less `Number` states although the gateway
  declares `hours`/`mins`.

See ADR-014 for the decision this proposal implements.

## Scope

In scope:

- `ResourceDto`: model `values` and `unitOfMeasure`.
- `ResourcePollingSupport`: resolve the payload as `value` -> `references` -> `values`; ask
  `PointTApiClient.tryGetResource()`; treat HTTP 404 as absence instead of failure; stop polling a
  resource that answered 404 in several consecutive cycles; ignore commands for such a channel.
- `ChannelResourceBinding.asOptional()` for resources that legitimately disappear between cycles
  (`boostRemainingTime` only exists while the boost runs).
- `StateMappers`: list readers read `value`/`references`/`values` and ignore blank entries;
  `durationAs(Unit)` converts the declared time unit into the unit the channel publishes.
- `CommandWriters.numberIn(Unit)` converts an incoming `QuantityType` into the resource's unit.
- `HeatpumpHandler` and `GatewayHandler`: unit-aware time channels, `boost-remaining-time` marked
  optional, `silent-mode-enabled` reports `auto` as ON.
- `thing-types.xml`, `README.md`, `docs/OPEN-QUESTIONS.md`.

Out of scope (blocked on captured gateway data):

- The correct resource path for `ch-status`. A heat pump may well have a central-heating status, but
  `heatSources/chStatus` is not it - re-pointing the path without a capture would be a guess.
- A `charge-remaining-time` channel. Probing `dhwCircuits/{id}/chargeRemainingTime` at discovery
  cannot work: like `boostRemainingTime`, that resource only exists while the charge is running, so
  an idle gateway would answer 404 for a resource that does exist.
- The write value shape of `silent-mode-enabled` (JSON boolean vs. `"on"`/`"off"` strings).

## Open Questions

- Which resource reports the central-heating/burner status on a `heatpump_single`, and does
  `/heatSources/hs1/chStatus` exist?
- Does `/dhwCircuits/dhw1/chargeRemainingTime` exist while a DHW single charge is running?
- Does the gateway accept a JSON boolean for `silent-mode-enabled`, or does it expect `"on"`/`"off"`
  like `away-mode-enabled` (ADR-011)?
