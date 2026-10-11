# ADR-015: HTTP 403 Is a Definitive Resource Answer, Like HTTP 404

## Status

> Accepted

## Context

ADR-009 established that HTTP 403 must not be mistaken for a dead access token: it is a
resource-specific permission gap (`User is unauthorized to access this resource`), so a 403 on one
resource must not invalidate the token or abort the other bound resources of that Thing. That
decision is not in question here and stays exactly as it is.

What ADR-009 did not decide is what a 403 means for the _poll loop_. `ResourcePollingSupport.poll()`
classifies an HTTP 404 as the gateway's definitive "this resource does not exist here" and stops
fetching that resource after three consecutive cycles (ADR-014). Every other status - 403 included -
falls through to the generic failure branch, which marks the channel `UNDEF`, counts a failure
message and, crucially, **retries the same resource in every following cycle for the lifetime of the
Thing**.

The 2026-10-10 `TRACE` capture of a K40 heat pump (`heatpump_single`) shows why that is wrong. Three
of its findings belong together.

First, `GET /resource/heatSources/chStatus` answers **HTTP 404** in every cycle (lines 267, 309, 344
of the capture), so the heat-source diagnostic added on 2026-10-09 ran and read all 15 candidates in
`BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_STATUS_PROBE_CANDIDATES`. Its
outcome:

| Probe candidate | Answer |
|---|---|
| `/heatSources/info`, `/heatSources/actualHeatDemand`, `/heatSources/actualModulation`, `/heatSources/emStatus`, `/heatSources/compressor/status`, `/heatSources/systemPressure`, `/heatSources/additionalHeater/operationMode` | 200 |
| `/heatSources/hs1/type`, `/heatSources/hs1/numberOfStarts` | 200 |
| `/heatSources/standbyMode`, `/heatSources/currentEmergencyMode`, `/heatSources/hs1/defrostActive`, `/heatSources/hs1/activefailure` | 404 |
| `/heatSources/hs1/chStatus`, `/heatSources/hs1/compressor/status` | **403** |

Two `INFO` lines are all the 403s produce today:

```text
Heat-source probe /heatSources/hs1/chStatus: failed with HTTP 403: ... failed with HTTP 403
Heat-source probe /heatSources/hs1/compressor/status: failed with HTTP 403: ... failed with HTTP 403
```

The mixed outcome matters more than the 403s themselves: `hs1/type` and `hs1/numberOfStarts` answer
200 on the same device in the same instant, so the `hs1` sub-id form is a real resource family and
`/heatSources/hs1/chStatus` is not a typo. The gateway answers 403 for a leaf it does not serve under
a sub-id it does serve - the same "not here" information a 404 carries in other parts of the tree.

Second, `GET /resource/recordings/heatSources/emon/total/compressor` and `.../eheater` answer **403**
in `ChildThingDiscoveryService` (lines 37-41 and 130-134) and are immediately, correctly treated as
"this gateway has no energy-monitoring hardware". Nothing in the discovery path waits for a second
opinion, because the answer is conclusive.

Third, a 403 is the least likely of all answers to change between two poll cycles: the 2026-08-15
incident behind ADR-009 was the same resource answering 403 across cycles (a scope gap on the
account), and ADR-009's own consequences section already records that "a refresh would not have fixed
a permission problem anyway".

Together: the binding already treats a 403 as conclusive where it probes for hardware, while the poll
loop treats it as transient and retries it forever. The distinction ADR-014 made between "definitive
answer" and "failure" was drawn for 404 only, and 403 belongs on the definitive side.

## Decision

1. `ResourcePollingSupport.poll()` handles HTTP 403 like HTTP 404: the channel reports `UNDEF`, the
   answer **counts as a response** for the Thing status (a permission gap is a resource condition, not
   a communication failure, so it can no longer push a reachable Thing `OFFLINE`), and the resource is
   added to `unsupportedChannelIds` after `FORBIDDEN_CYCLES_BEFORE_UNSUPPORTED` (3) consecutive
   cycles, logging the decision once at `INFO`. From then on it is neither fetched nor written to -
   the write path already ignores commands for unsupported channels.
1. The consecutive-403 counter is kept separately from the consecutive-404 counter, so the two cannot
   dilute each other: a resource that alternates between 403 and 404 is still an unreachable resource
   three cycles later. Only a successful fetch resets the 403 counter.
1. The three-cycle threshold also applies to resources declared via `ChannelResourceBinding.asOptional()`.
   "This resource is momentarily not there" (the optional case - a remaining time that only exists
   while its process runs) and "this account may not read this resource" are different conditions, and
   only the first one justifies an unbounded retry. An optional resource that answers 403 keeps its
   `UNDEF` channel but is dropped like any other.
1. The access token is **not** invalidated on a 403. It stays a `PointTApiException` (ADR-009) and the
   remaining bindings of the cycle are still attempted.
1. `PointTApiClient.tryGetResource()` is unchanged: it continues to model HTTP 404 as "absent"
   (`Optional.empty()`) for the discovery probes that call it. The 403 classification for the poll
   loop lives in `poll()`, which already owns the 404-to-`handleAbsentResource()` mapping.

**Alternatives considered:**

- **Map 403 to `Optional.empty()` in `tryGetResource()`, so the poll loop needs no new branch.** Less
  code, but it would silently change the meaning of that method for every caller: a discovery probe
  that gets a 403 because the _account_ lacks a scope would then read as "the hardware is absent",
  which is a different and unverifiable claim. The poll loop is the only place where "absent" and
  "denied" lead to the same action, so the decision belongs there - which also keeps ADR-009's
  "`tryGetResource` owns the 404 classification" statement true.
- **Keep retrying a 403 forever, but log it once at `INFO` instead of once per cycle.** Fixes the log
  noise only. The request per cycle - the actual cost measured in the capture - would stay, and the
  1.5 requests/second this gateway already generates leave no room for a permanently useless one.
- **Invalidate the access token on a persistent 403, to force a re-authorization.** Rejected: ADR-009
  decided the opposite for good reason, and a 403 is about the account's permission, not the token's
  validity. The action a user can take (grant the missing scope / re-authorize the account) is already
  reachable through the account's `authUrl`.
- **Drop a 403 resource immediately, without a threshold.** Reacts one cycle faster but disables a
  channel on a single flaky answer; the five-minute HTTP 504 storm in the 2026-10-09 capture is the
  precedent ADR-014 used for the same threshold, and it applies here unchanged.

## Consequences

### Positive

- A resource this account may not read stops consuming a request and a `DEBUG` line per poll cycle.
  On the captured gateway that is one `GET /resource/heatSources/hs1/*` per cycle for the probe
  candidates plus, for the same hardware class, the two `recordings/heatSources/emon/*` paths that the
  `energy-monitoring` Thing binds.
- The per-cycle failure now distinguishes three cases that used to be two: resource missing (404),
  resource forbidden (403) and communication failure (5xx/timeout). Only the last one holds a failure
  message and can drive the Thing `OFFLINE`.
- The `INFO` line names the resource path, the channel and the number of consecutive cycles, so a
  permission gap is diagnosable from the log - the same evidence standard ADR-014 set for a missing
  resource.

### Negative

- A 403 that is lifted later - by granting the scope on the Bosch account, which requires a
  re-authorization and therefore a binding restart - is not picked up until the Thing is
  re-initialized. A Thing restart re-reads it, exactly like the ADR-014 404 case.
- A genuinely flaky 403 that happens to answer three times in a row disables the channel until the
  next Thing initialization. This is the same trade-off ADR-014 accepted for 404, and a 403 is even
  less likely to be transient in practice.
- The two consecutive-failure counters add state to `ResourcePollingSupport`. They are separate on
  purpose (decision 2) but this does mean a resource that alternates 403/404 needs three cycles of
  _that_ status, not three cycles in total.

## Evidence Notes

- The 2026-10-10 capture also confirms the probe diagnostics are working as intended for the two paths
  that are genuinely absent on this device: `heatSources/chStatus` and
  `heatingCircuits/hc1/boostTemperature` are fetched three times, then dropped (`INFO` once), and
  `heatSources/compressor/status` carries the live heat-pump state (`off`, with
  `actualModulation = 0.0 %`, `actualHeatDemand = ["ch"]`, `emStatus = notConnected`) while
  `ch-status` stays `UNDEF`.
- The capture was taken in a standby window (outdoor ~10.3 °C, supply/return 33.x/32.6 °C, compressor
  `off`, `numberOfStarts` constant at 258, `workingTime/totalSystem` constant at 655825 s). The
  remaining open question from ADR-014 - which resource reports the central-heating status while the
  heat pump is actually heating - therefore needs a second capture during a heating cycle; see
  `docs/OPEN-QUESTIONS.md`.

---

_Related: [ADR-009](009-http-401-vs-403-classification.md) (401 vs. 403 classification),
[ADR-014](014-resource-envelope-absence-and-units.md) (404 handling and the unsupported-resource
threshold this ADR extends)._
