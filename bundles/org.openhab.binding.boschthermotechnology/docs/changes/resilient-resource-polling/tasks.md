# Tasks: Resilient Resource Polling

## 1. `ResourcePollingSupport.poll()`

- [x] 1.1 Split the current single try/catch into two phases: (a) acquire `accessToken` /
      `apiClient` once - a failure here (including `PointTAuthException`) still aborts the whole
      cycle immediately, since nothing can be fetched without them; (b) the `for` loop over
      `bindings`, with its own try/catch per iteration.
- [x] 1.2 Inside the loop, catch `PointTAuthException` separately from `PointTApiException`: on
      token rejection, invalidate the token, set `OFFLINE`/`COMMUNICATION_ERROR`, and stop
      attempting the remaining bindings for this cycle (`return`) - a rejected token will fail
      every remaining call the same way, so there is nothing to gain from continuing the loop.
- [x] 1.3 Inside the loop, catch `PointTApiException` per binding: log at `DEBUG` with the
      resource path and failure reason, update that binding's channel to `UnDefType.UNDEF`
      (distinct from the existing `UnDefType.NULL` used for "resource returned no value" -
      `UNDEF` means "could not fetch", not "fetched, value absent"), and continue the loop.
- [x] 1.4 Track how many bindings succeeded in the cycle. After the loop: `ONLINE` if at least one
      succeeded, otherwise `OFFLINE`/`COMMUNICATION_ERROR` using the last failure's message.

## 2. `HeatpumpHandler.discoverCircuitsAndStartPolling()`

- [x] 2.1 Change `initialize()` from `discoveryFuture = scheduler.submit(() -> ...)` (one-shot) to
      `discoveryFuture = scheduler.scheduleWithFixedDelay(() -> ..., 0, config.refreshInterval,
      TimeUnit.SECONDS)` - a failed discovery attempt must be retried automatically, the same way a
      failed poll cycle already is. Change the field type from `Future<?>` to `ScheduledFuture<?>`.
- [x] 2.2 At the top of `discoverCircuitsAndStartPolling()`, add a no-op guard: if `pollingSupport
      != null`, return immediately - discovery already succeeded on an earlier scheduled attempt,
      and must not rebuild channels or reconstruct `ResourcePollingSupport` on every subsequent
      invocation. Do not attempt to self-cancel `discoveryFuture` from within this method (a race
      against the field not yet being published on the very first, zero-delay execution); leaving
      the repeating schedule running as a cheap no-op after success is the simpler, race-free
      option.
- [x] 2.3 Split the `heatingCircuits` and `dhwCircuits` list calls into their own try/catch blocks
      so a failure on one does not prevent the other from being attempted in the same cycle.
      `PointTAuthException` on either call still aborts the remaining call immediately (token
      invalid for both). A plain `PointTApiException` on either call: log at `DEBUG`, note the
      failure, but still attempt the other call.
- [x] 2.4 Only proceed past both calls (to the existing empty-lists-means-failure check, channel
      building, and `ResourcePollingSupport` construction) if neither call threw
      `PointTApiException` - a partial result must not rebuild this thing's dynamic channel groups
      (see the existing `$QA` comment in that method).

## 3. Edge cases

- [x] 3.1 Confirm behavior when a handler's `bindings` list has exactly one entry (e.g. any future
      single-channel handler) - one failure must still correctly produce `OFFLINE`, not divide by
      zero or otherwise misbehave.
- [x] 3.2 Confirm `handleCommand()` is unaffected - out of scope per `proposal.md`, verify no
      accidental shared state was introduced between `poll()`'s new per-binding tracking and
      `handleCommand()`.
- [x] 3.3 `HeatpumpHandler`: confirm `dispose()` still correctly cancels the (now repeating)
      `discoveryFuture` - `ScheduledFuture.cancel(true)` on a `scheduleWithFixedDelay` future stops
      future executions the same way it already does for a one-shot `Future`.

## 4. Tests (`$QA`, name after the scenarios in `specs/polling/spec.md`)

- [x] 4.1 One binding fails (`PointTApiException`), others succeed → failed channel `UNDEF`,
      others updated, status `ONLINE`.
- [x] 4.2 All bindings fail → status `OFFLINE`/`COMMUNICATION_ERROR`.
- [x] 4.3 A binding fails with `PointTAuthException` partway through → remaining bindings not
      attempted, token invalidated, status `OFFLINE`/`COMMUNICATION_ERROR`.
- [x] 4.4 `GatewayHandler`: first-ever poll has a mix of success/failure → status reaches `ONLINE`
      → `triggerChildDiscoveryScan()` is invoked (mock/verify the discovery trigger callback).
- [x] 4.5 `HeatpumpHandler`: `heatingCircuits` fails, `dhwCircuits` succeeds (or vice versa) in the
      same attempt → both calls were attempted (verify no early return skipped the second one),
      channels are not built, status `OFFLINE`.
- [x] 4.6 `HeatpumpHandler`: first discovery attempt fails, a later scheduled attempt succeeds →
      channels are built, `ResourcePollingSupport` starts, status reaches `ONLINE`.
- [x] 4.7 `HeatpumpHandler`: after a successful discovery, a further scheduled invocation of
      `discoverCircuitsAndStartPolling()` is a no-op (no second `updateThing()`/channel rebuild).

## 5. Documentation

- [x] 5.1 Update `ResourcePollingSupport`'s class/method Javadoc to describe the new per-binding
      isolation behavior (currently documents the old fail-fast loop).
- [x] 5.2 Update `HeatpumpHandler.discoverCircuitsAndStartPolling()`'s Javadoc to describe the
      retry-until-success behavior and the no-op guard.
- [x] 5.3 Amend ADR-006 per `$Architect` (tracked separately, not a `$Dev` task).
