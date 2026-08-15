# ADR-009: HTTP 401 Is an Access-Token Rejection, HTTP 403 Is a Resource-Specific Failure

## Status

> Accepted

## Context

`PointTApiClient.send(Request)` has always treated HTTP 401 and HTTP 403 identically: both throw
`PointTAuthException`, and both `ResourcePollingSupport.poll()` and
`HeatpumpHandler.discoverCircuitsAndStartPolling()` react to that exception by invalidating the
access token and aborting every remaining bound resource fetch / list call in the current
cycle/attempt immediately - reasonable when the token really is dead, since every other call would
fail identically.

This was observed live (2026-08-15): the `energy-monitoring` Thing's first bound resource,
`recordings/heatSources/actualCHPower`, returned HTTP 403 with body `"message":"User is
unauthorized to access this resource"`. The very next poll cycle (for the `gateway` Thing, sharing
the same account's token) succeeded normally with the same token, proving it was never actually
invalid - the 403 was specific to that one resource (a permission/scope gap for that account, not
an expired/rejected token). Treating it as a token rejection anyway meant: the token was
invalidated for no reason, the two other bound resources on that Thing (`actualDHWPower`,
`totalConsumedEnergy`) were never even attempted, and the Thing went `OFFLINE
(COMMUNICATION_ERROR)` - a state it will re-enter on every future poll cycle, since the underlying
cause does not go away with a token refresh.

See `docs/changes/per-resource-auth-error-isolation/proposal.md` for the full incident writeup and
scope. The design below was confirmed directly with the maintainer, including the decision to keep
isolating (not aborting) on HTTP 401 too, differing from 403 only in whether the token gets
invalidated.

## Decision

1. `PointTApiClient.send(Request)` throws `PointTAuthException` for HTTP 401 only. HTTP 403 falls
   through to the existing generic non-2xx branch - a plain `PointTApiException` carrying
   `httpStatus = 403`, handled exactly like a 500 or 504 already is.
1. `ResourcePollingSupport.poll()`'s per-binding loop no longer aborts the remaining bindings when
   `PointTAuthException` occurs. It still calls `invalidateAccessToken()` (a 401 means the token is
   genuinely dead and must be refreshed before the next cycle), still marks that one resource's
   channel `UnDefType.UNDEF`, but the loop continues - identical to how a plain
   `PointTApiException` is already handled, plus the token invalidation as the one extra step.
1. `HeatpumpHandler.discoverCircuitsAndStartPolling()`'s two list-call `catch` blocks get the same
   treatment: a `PointTAuthException` on `heatingCircuits` no longer prevents `dhwCircuits` from
   being attempted in the same discovery attempt, and vice versa - mirroring the isolation a plain
   `PointTApiException` already gets there per ADR-006.
1. The initial access-token/API-client acquisition step in both `poll()` and
   `discoverCircuitsAndStartPolling()` (before anything has been fetched yet) is unchanged - still
   aborts immediately on any failure, since there is nothing yet to isolate from.

**Alternatives considered:**

- **Keep 401 and 403 both as `PointTAuthException`, but stop invalidating the token on the _second_
  consecutive 401/403 within one refresh window (rate-limit re-invalidation).** Rejected: this
  still misclassifies a permission-only 403 as an auth problem on the very first occurrence -
  exactly the bug this ADR fixes - and adds statefulness (a "have we already retried this cycle"
  flag) for a problem the HTTP status code already answers directly.
- **Introduce a third exception type, e.g. `PointTForbiddenException`, for 403 instead of letting it
  fall through to plain `PointTApiException`.** Rejected: nothing in the codebase needs to
  distinguish "generic API failure" from "403 specifically" beyond what `PointTApiException
  .getHttpStatus()` already provides (the same mechanism `tryGetResource` already uses to
  special-case 404) - a new exception subtype would be an unused distinction.
- **Have `ResourcePollingSupport.poll()` retry the specific 401-failing binding once, immediately,
  after a token refresh, instead of waiting for the next scheduled cycle.** Rejected as a larger
  change than this incident calls for - the existing `refreshInterval`-based retry (the whole cycle
  runs again shortly) was already judged sufficient for `PointTApiException` in the
  `resilient-resource-polling` change, and a 401 isolated the same way does not need a different
  answer.

## Consequences

### Positive

- A resource-specific 403 (missing scope, unsupported hardware, account tier) can no longer take
  down an entire Thing's poll cycle or needlessly invalidate a perfectly valid access token.
- `HeatpumpHandler` circuit discovery is now resilient to a 401 on one list call the same way it
  already was to a generic API failure - one bad call no longer wastes the other, valid, call's
  result for that attempt.
- The change is small and localized: one `if` condition in `PointTApiClient`, and two `catch`
  blocks each in `ResourcePollingSupport` and `HeatpumpHandler` that now do what their neighboring
  `PointTApiException` catch already did, plus the token invalidation.

### Negative

- A genuinely dead token (401) now causes every remaining binding in the current cycle to also fail
  (each with its own 401, each logged and marked `UNDEF`) instead of aborting after the first one -
  more wasted HTTP calls in that specific cycle, in exchange for consistent, simple, per-binding
  handling and matching what was explicitly requested. The next cycle starts with a freshly
  refreshed token regardless.
- If a 403 turns out to be caused by something other than a resource-specific permission gap (e.g.
  a misconfigured client outside this binding's control), it will no longer trigger a token refresh
  attempt the way it used to - though a refresh would not have fixed a permission problem anyway,
  so this is only a loss for a hypothetical case not observed in practice.

## Diagram

```mermaid
sequenceDiagram
    participant P as ResourcePollingSupport.poll()
    participant C as PointTApiClient
    participant G as PointT API

    P->>C: getResource(actualCHPower)
    C->>G: GET .../actualCHPower
    G-->>C: HTTP 403 (permission gap)
    C-->>P: throws PointTApiException(httpStatus=403)
    P->>P: channel = UNDEF, continue loop (no token invalidation)
    P->>C: getResource(actualDHWPower)
    C->>G: GET .../actualDHWPower
    G-->>C: HTTP 200
    C-->>P: ResourceDto
    P->>P: channel updated, succeeded++
```

---

_See `docs/changes/per-resource-auth-error-isolation/` for the full proposal, delta spec, and task
checklist this ADR was written for._
