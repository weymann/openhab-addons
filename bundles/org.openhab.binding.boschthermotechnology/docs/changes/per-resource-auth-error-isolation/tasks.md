# Tasks: Per-Resource Auth-Error Isolation

## 1. `PointTApiClient`

- [x] 1.1 In `send(Request)`, only throw `PointTAuthException` for `HttpStatus.UNAUTHORIZED_401`.
      Remove `HttpStatus.FORBIDDEN_403` from that condition so a 403 falls through to the existing
      generic `!HttpStatus.isSuccess(status)` branch (plain `PointTApiException` carrying
      `httpStatus = 403`).
- [x] 1.2 Update every `@throws PointTAuthException if the token is rejected (HTTP 401/403)` Javadoc
      tag on `listGateways`, `getResource`, `tryGetResource`, `listResourceIds`, `putResource` to
      `(HTTP 401)`.

## 2. `PointTAuthException`

- [x] 2.1 Update the class Javadoc: "thrown when the PointT API responds with HTTP 401 or 403" →
      "thrown when the PointT API responds with HTTP 401". Add a note that HTTP 403 is now treated
      as a resource-specific failure (`PointTApiException`, not this subtype) - see ADR-009.

## 3. `ResourcePollingSupport.poll()`

- [x] 3.1 In the per-binding loop's `catch (PointTAuthException e)` block: remove the
      `statusUpdater.updateStatus(...)` call and the `return`. Instead, keep
      `accessProvider.invalidateAccessToken()`, log at `DEBUG`, and - like the
      `catch (PointTApiException e)` block right below it - set this binding's channel to
      `UnDefType.UNDEF` and record `lastFailureMessage`, then let the loop continue.
- [x] 3.2 Leave the initial access-token/API-client acquisition `catch` blocks (before the loop)
      unchanged - nothing has been fetched yet at that point, so there is nothing to isolate from.
- [x] 3.3 Update the class/method Javadoc describing the old "access-token rejection aborts the
      cycle immediately" behavior to describe the new per-binding isolation instead.

## 4. `HeatpumpHandler.discoverCircuitsAndStartPolling()`

- [x] 4.1 In the `heatingCircuits` list call's `catch (PointTAuthException e)` block: remove the
      `updateStatus(...)` call and the `return`. Instead, keep `gatewayHandler.invalidateAccessToken()`,
      log at `DEBUG`, and set `discoveryFailed = true` / `lastFailureMessage = e.getMessage()` like
      the `catch (PointTApiException e)` block right below it, so the `dhwCircuits` call is still
      attempted afterward.
- [x] 4.2 Apply the same change to the `dhwCircuits` list call's `catch (PointTAuthException e)`
      block.
- [x] 4.3 Leave the initial access-token/API-client acquisition `catch` blocks (before either list
      call) unchanged - same reasoning as 3.2.

## 5. Tests (`$QA`, name after the scenarios in `specs/polling/spec.md`)

- [x] 5.1 `PointTApiClientTest`: add a case asserting HTTP 403 now throws a plain
      `PointTApiException` (not `PointTAuthException`) carrying `httpStatus = 403` - mirroring the
      existing `whenGetResourceReceives500ThenThrowsApiExceptionCarryingHttpStatus` test. Keep the
      existing 401 → `PointTAuthException` test as-is.
- [x] 5.2 `ResourcePollingSupportTest`: rewrite
      `whenAccessTokenRejectedMidCycleThenRemainingBindingsAreNotAttempted` (the old, now-incorrect
      behavior) into a test asserting the opposite - remaining bindings ARE attempted, the failed
      one goes `UNDEF`, the token is invalidated, and the Thing still reaches `ONLINE` if another
      binding succeeds. Add a case for "every binding fails with 401 → `OFFLINE`/
      `COMMUNICATION_ERROR`".
- [x] 5.3 `HeatpumpHandlerTest`: add a case mirroring
      `whenHeatingCircuitsFailsThenDhwCircuitsIsStillAttempted` but with the `heatingCircuits` call
      throwing `PointTAuthException` instead of a plain `PointTApiException`, asserting
      `dhwCircuits` is still attempted and the access token is invalidated.

## 6. Documentation

- [x] 6.1 Write ADR-009 documenting the 401-vs-403 classification decision and the isolation change,
      referencing the live `energy-monitoring` 403 incident.

---

_Stored at
`org.openhab.binding.boschthermotechnology/docs/changes/per-resource-auth-error-isolation/tasks.md`._
