# Proposal: Per-Resource Auth-Error Isolation (HTTP 401 vs. 403)

## Intent

`PointTApiClient` currently treats both HTTP 401 and HTTP 403 as the same thing: an access-token
rejection (`PointTAuthException`). `ResourcePollingSupport.poll()` and
`HeatpumpHandler.discoverCircuitsAndStartPolling()` both react to that exception by aborting every
remaining bound resource in the current cycle/attempt immediately - reasonable when the token
really is dead, since every other call would fail identically, so nothing is gained from
attempting them.

This was observed live (2026-08-15, `energy-monitoring` Thing): the first bound resource,
`recordings/heatSources/actualCHPower`, returned HTTP 403 with body
`"message":"User is unauthorized to access this resource"`. That is a **resource-specific
permission gap**, not a rejected token - the very next poll cycle (for the `gateway` Thing, sharing
the same account's token) succeeded normally with the same, un-refreshed-yet token still valid
milliseconds later. Treating it as a token rejection anyway meant: the token was invalidated
needlessly, the remaining two bindings (`actualDHWPower`, `totalConsumedEnergy`) were never even
attempted even though they may well have succeeded, and the whole Thing went `OFFLINE
(COMMUNICATION_ERROR)` - a state it will re-enter on every future poll cycle for exactly the same
reason, since the underlying cause (this account is not permitted to read that specific recording)
does not go away with a token refresh.

This proposal narrows "access-token rejection" to HTTP 401 only, and changes both
`ResourcePollingSupport.poll()` and `HeatpumpHandler`'s circuit discovery so that an access-token
rejection (however it now happens - user confirmed keeping isolation for 401 too) no longer aborts
the remaining bindings/calls in the same cycle either, matching the isolation `PointTApiException`
already gets. The two remaining differences between a 401 and any other resource failure are purely
about the _token_: a 401 still invalidates the access token (so the next cycle gets a fresh one); a
403 does not.

## Scope

In scope:

- `PointTApiClient`: only HTTP 401 is classified as an access-token rejection going forward. HTTP
  403 falls through to the existing generic non-2xx handling (a plain `PointTApiException` carrying
  `httpStatus = 403`, exactly like a 500 or 504 already does).
- `ResourcePollingSupport.poll()`: an access-token rejection on one bound resource no longer aborts
  the remaining bindings in the cycle. It still invalidates the access token and still marks that
  one resource's channel `UnDefType.UNDEF`, then the loop continues exactly like a plain
  `PointTApiException` does today.
- `HeatpumpHandler.discoverCircuitsAndStartPolling()`: an access-token rejection on the
  `heatingCircuits` list call no longer prevents the `dhwCircuits` list call from being attempted in
  the same discovery attempt, and vice versa - mirroring the isolation `PointTApiException` already
  gets there (ADR-006 "Heatpump circuit discovery resilience").
- Javadoc updates on `PointTApiClient`, `PointTAuthException` reflecting the narrowed (401-only)
  definition.

Out of scope:

- `ResourcePollingSupport.poll()`'s and `HeatpumpHandler.discoverCircuitsAndStartPolling()`'s
  initial access-token/API-client acquisition step (before any resource has been fetched) - there is
  nothing to isolate from yet at that point, so it still aborts immediately on any failure. Unchanged
  from the `resilient-resource-polling` change.
- `ResourcePollingSupport.handleCommand()` (command writes) - a write targets exactly one resource;
  unaffected, same reasoning as the `resilient-resource-polling` change.
- `GatewayHandler.fetchGatewayProperties()` - already out of scope per the `resilient-resource-polling`
  proposal (auxiliary metadata, never affects `ThingStatus`); unaffected by this change too.
- `AccountBridgeHandler`'s and `SingleKeyIdAuthClient`'s own `PointTAuthException` usage (refresh
  token itself rejected/expired at the SingleKey ID token endpoint) - a completely different failure
  mode (the _refresh_ token, not the PointT API's response to a resource call) already requiring the
  user to redo the manual login; not affected by how `PointTApiClient` classifies HTTP 401 vs. 403.
- Any change to how `ChildThingDiscoveryService`/`GatewayDiscoveryService` handle exceptions - both
  already catch the `PointTApiException` supertype generically, so narrowing which HTTP status
  produces which subtype does not change their behavior.
- Deciding _why_ a given resource returns 403 (missing OAuth scope, hardware not present, account
  tier) or surfacing that reason to the user beyond the existing `DEBUG`/`WARN` log and
  `ThingStatusDetail` - out of scope; this proposal only stops a per-resource permission gap from
  being misdiagnosed as a dead token.

## Open Questions

None - the design was confirmed directly with the maintainer: HTTP 401 still invalidates the access
token and both 401 and 403 no longer abort the remaining bindings in a cycle; only 403 skips token
invalidation.

---

_Stored at
`org.openhab.binding.boschthermotechnology/docs/changes/per-resource-auth-error-isolation/proposal.md`._
