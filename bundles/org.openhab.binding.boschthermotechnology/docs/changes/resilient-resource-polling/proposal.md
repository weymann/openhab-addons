# Proposal: Resilient Resource Polling

## Intent

`ResourcePollingSupport.poll()` currently wraps its entire `for` loop over a Thing's bound
resources in one try/catch. The first resource that fails aborts the whole poll cycle: no further
bindings in that cycle are attempted, and the Thing goes `OFFLINE` even if every other resource
would have succeeded.

This was observed live: on initial gateway setup, the very first poll cycle hit an upstream `504`
on `outdoor_t1` (a transient PointT API timeout, not a missing feature). The gateway bridge never
reached `ONLINE`, which meant `triggerChildDiscoveryScan()` never fired - the eight ADR-006 child
things (heatpump, PV, pool, ...) were never proposed for discovery, even though the account and
gateway itself authenticated fine and most other resources would likely have succeeded.

The reference implementation this binding was built from (`buderus_ha`'s
`BuderusDataUpdateCoordinator._async_update_data`) already handles this correctly: it fetches each
resource in its own try/except, collects failures separately, and only fails the whole update if
literally none of the resources could be fetched. A single flaky resource degrades gracefully
instead of taking the whole Thing down.

**Extension:** `HeatpumpHandler.discoverCircuitsAndStartPolling()` has a related but distinct - and
worse - version of the same underlying problem. It runs once via `scheduler.submit(...)` from
`initialize()`, before `ResourcePollingSupport` is even constructed, to fetch `heatingCircuits`/
`dhwCircuits` and build this thing's dynamic channel groups (ADR-006). A single failed call aborts
the whole attempt exactly like the old `poll()` did, but unlike `poll()` there is no repeating
schedule wrapping it: if it fails once, the `heatpump` Thing stays `OFFLINE` with zero channels
forever, with nothing left to retry it short of a manual disable/enable or config edit.

## Scope

In scope:

- `ResourcePollingSupport.poll()`: isolate each binding's resource fetch so one failure does not
  prevent the others in the same cycle from being attempted.
- Channel state on a per-resource failure: `UNDEF`, not left stale.
- Thing status decision: `ONLINE` if at least one bound resource succeeded in the cycle,
  `OFFLINE`/`COMMUNICATION_ERROR` only if all of them failed.
- Preserving the existing fast-abort behavior for `PointTAuthException` (token rejection) - every
  remaining call in that cycle would fail for the same reason, so there is nothing to gain from
  attempting them individually.
- `HeatpumpHandler.discoverCircuitsAndStartPolling()`: isolate the `heatingCircuits` and
  `dhwCircuits` calls from each other (attempt both even if one throws, mirroring the
  `ResourcePollingSupport` isolation above), and replace the one-shot `scheduler.submit(...)` with
  a repeating `scheduler.scheduleWithFixedDelay(...)` on `config.refreshInterval` so a failed
  attempt is retried automatically instead of leaving the Thing permanently `OFFLINE`. Only build
  channels and start `ResourcePollingSupport` once _both_ circuit-list calls succeeded without
  exception in the same attempt - a partial result must not rebuild this thing's dynamic channel
  groups (see the existing `$QA` reasoning in that method about not silently unlinking Items).

Out of scope:

- `ResourcePollingSupport.handleCommand()` (command writes) - a write targets exactly one
  resource, there is no "other bindings in the same cycle" to isolate from.
- `GatewayHandler.fetchGatewayProperties()` - already fails silently per-property and does not
  affect `ThingStatus`; unaffected by this change.
- `ChildThingDiscoveryService`'s own probes and the `tryGetResource`/HTTP-status-aware exception
  gap ADR-006 flagged for 404-vs-other-error discovery signals - a separate, already-tracked
  concern, not addressed here.
- Retry/backoff _within_ a single poll cycle or a single discovery attempt (e.g. re-attempting a
  failed resource before moving on to the next one) - out of scope; the existing
  `refreshInterval`-based re-attempt (of the whole poll cycle, or the whole discovery attempt) is
  considered sufficient.
- `AccountBridgeHandler`'s own OAuth token refresh error handling - it performs one action (refresh
  the token), not a fan-out over independent bindings, so there is nothing to isolate; a failed
  refresh going `OFFLINE` is already correct as-is.
- `WaterSoftenerHandler` - intentional placeholder, never polls anything (see ADR-006).

## Open Questions

- Should a per-resource failure be logged at `DEBUG` (current level for poll failures) or `WARN`?
  Proposal below uses `DEBUG`, matching the reference implementation and the existing log level
  for this failure class, to avoid log spam on flaky connections.
