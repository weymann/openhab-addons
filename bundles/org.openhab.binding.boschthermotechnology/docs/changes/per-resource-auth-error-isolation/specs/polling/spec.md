# Polling Delta: Per-Resource Auth-Error Isolation

Relative to `docs/changes/resilient-resource-polling/specs/polling/spec.md` (the most recent
statement of the `polling` domain's behavior - not yet archived into `docs/specs/polling/spec.md`
at the time this delta is written; both changes' deltas apply in sequence to that domain).

## ADDED Requirements

### Requirement: Only HTTP 401 is classified as an access-token rejection

The binding SHALL treat an HTTP 401 response from the PointT API as an access-token rejection and
SHALL invalidate the access token when it occurs. The binding SHALL treat an HTTP 403 response as a
resource-specific failure and SHALL NOT invalidate the access token when it occurs.

#### Scenario: HTTP 401 on one bound resource invalidates the access token

- GIVEN a poll cycle with multiple bound resources
- WHEN one bound resource fetch fails with HTTP 401
- THEN the access token is invalidated

#### Scenario: HTTP 403 on one bound resource does not invalidate the access token

- GIVEN a poll cycle with multiple bound resources
- WHEN one bound resource fetch fails with HTTP 403
- THEN the access token is not invalidated
- AND that resource's channel is set to `UNDEF`

## MODIFIED Requirements

### Requirement: Access-token rejection no longer aborts the remaining bindings in a poll cycle

(Previously: "Access-token rejection still aborts the cycle immediately" - a resource fetch failing
because the access token was rejected (HTTP 401/403) aborted every remaining bound resource fetch
in that poll cycle immediately, without attempting them.)

`ResourcePollingSupport.poll()` SHALL attempt every remaining bound resource in a poll cycle even
after an earlier bound resource in the same cycle failed because the access token was rejected
(HTTP 401).

#### Scenario: HTTP 401 on one bound resource does not prevent the others from being polled

- GIVEN a Thing with multiple channel-resource bindings
- WHEN one bound resource fetch fails with HTTP 401 during a poll cycle
- THEN every other bound resource in that same cycle is still fetched
- AND the channels for the successful fetches are updated with their new values

#### Scenario: Thing still reaches ONLINE despite an HTTP 401/403 elsewhere in the same cycle

- GIVEN a Thing with multiple channel-resource bindings
- WHEN one bound resource fails with HTTP 401 or HTTP 403 and at least one other bound resource
  succeeds during the same poll cycle
- THEN the Thing status is set to `ONLINE`

#### Scenario: Every bound resource failing with HTTP 401 still sets the Thing OFFLINE

- GIVEN a Thing with multiple channel-resource bindings
- WHEN every bound resource in a poll cycle fails with HTTP 401
- THEN the Thing status is set to `OFFLINE` with detail `COMMUNICATION_ERROR`

### Requirement: Heatpump circuit discovery isolates an access-token rejection on one list call from the other

(Previously: "Heatpump circuit discovery isolates its two list calls" only isolated a plain API
failure on `heatingCircuits`/`dhwCircuits` from each other; an access-token rejection on either
call still aborted the whole discovery attempt immediately without attempting the other call.)

`HeatpumpHandler`'s circuit discovery SHALL attempt the `dhwCircuits` list call even if the
`heatingCircuits` list call failed because the access token was rejected (HTTP 401), and vice versa.
As before (unchanged by this delta), a failure on either call - for any reason, including an access-
token rejection - SHALL still prevent this discovery attempt from building or rebuilding this
Thing's channels; only a discovery attempt where both calls succeed builds channels.

#### Scenario: HTTP 401 on the heatingCircuits list call still allows the dhwCircuits list call to be attempted

- GIVEN a `heatpump` Thing performing its circuit discovery
- WHEN the `heatingCircuits` list call fails because the access token was rejected (HTTP 401)
- THEN the `dhwCircuits` list call is still attempted in the same discovery attempt

---

_Stored at
`org.openhab.binding.boschthermotechnology/docs/changes/per-resource-auth-error-isolation/specs/polling/spec.md`._
