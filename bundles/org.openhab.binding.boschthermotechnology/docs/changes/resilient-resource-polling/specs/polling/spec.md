# Polling Delta: Resilient Resource Polling

First spec written for the `polling` domain - all requirements below are `ADDED` relative to
`docs/specs/polling/spec.md` (which does not exist yet; created on archive of this change).

## ADDED Requirements

### Requirement: Per-resource failure isolation within a poll cycle

`ResourcePollingSupport.poll()` SHALL attempt every bound resource in a poll cycle regardless of
whether an earlier bound resource in the same cycle failed.

#### Scenario: One resource times out, the others still get polled

- GIVEN a Thing with multiple channel-resource bindings
- WHEN one bound resource fetch fails with a non-2xx HTTP status (e.g. `504`) during a poll cycle
- THEN every other bound resource in that same cycle is still fetched
- AND the channels for the successful fetches are updated with their new values

### Requirement: Failed resource's channel state

`ResourcePollingSupport.poll()` SHALL update the channel bound to a failed resource fetch to
`UNDEF` and SHALL log the failure at `DEBUG` level with the resource path and failure reason.

#### Scenario: Failing resource's channel goes UNDEF

- GIVEN a channel bound to a resource that fails during a poll cycle
- WHEN that poll cycle completes
- THEN the channel's state is `UNDEF`
- AND a `DEBUG`-level log entry records the resource path and failure reason

### Requirement: Thing status reflects the overall cycle outcome

`ResourcePollingSupport.poll()` SHALL set the Thing status to `ONLINE` if at least one bound
resource succeeded during the cycle, and SHALL only set it to `OFFLINE` with detail
`COMMUNICATION_ERROR` if every bound resource in the cycle failed.

#### Scenario: Some resources fail, at least one succeeds

- GIVEN a Thing with multiple channel-resource bindings
- WHEN at least one bound resource succeeds during a poll cycle, even if others in the same cycle
  fail
- THEN the Thing status is set to `ONLINE`

#### Scenario: Every bound resource fails

- GIVEN a Thing with multiple channel-resource bindings
- WHEN every bound resource fails during a poll cycle
- THEN the Thing status is set to `OFFLINE` with detail `COMMUNICATION_ERROR`

### Requirement: Access-token rejection still aborts the cycle immediately

`ResourcePollingSupport.poll()` SHALL abort the remaining bound resource fetches for a cycle
immediately, without attempting them, when a resource fetch throws because the access token was
rejected, and SHALL invalidate the access token and set the Thing status to `OFFLINE` with detail
`COMMUNICATION_ERROR`.

#### Scenario: Access token rejected mid-cycle

- GIVEN a poll cycle in progress with bound resources still unfetched
- WHEN a bound resource fetch throws because the access token was rejected (HTTP `401`/`403`)
- THEN the remaining bound resources in that cycle are not attempted
- AND the access token is invalidated
- AND the Thing status is set to `OFFLINE` with detail `COMMUNICATION_ERROR`

### Requirement: Heatpump circuit discovery isolates its two list calls

`HeatpumpHandler`'s one-time circuit discovery SHALL attempt both the `heatingCircuits` and
`dhwCircuits` list calls in the same attempt regardless of whether the other one failed, and SHALL
only proceed to build this thing's dynamic channel groups if both calls completed without an
exception.

#### Scenario: One circuit-list call fails, the other is still attempted

- GIVEN a `heatpump` Thing performing its circuit discovery
- WHEN the `heatingCircuits` list call fails with a non-2xx HTTP status
- THEN the `dhwCircuits` list call is still attempted in the same discovery attempt

#### Scenario: A partial result does not rebuild channels

- GIVEN a `heatpump` Thing performing its circuit discovery
- WHEN either circuit-list call fails during a discovery attempt
- THEN this thing's channel groups are not built or rebuilt from the other, possibly successful,
  call's result
- AND the Thing status is set to `OFFLINE` with detail `COMMUNICATION_ERROR`

### Requirement: Heatpump circuit discovery is retried until it succeeds

`HeatpumpHandler` SHALL retry its circuit discovery on the same cadence as `config.refreshInterval`
until it succeeds, instead of attempting it only once; once it has succeeded and started
`ResourcePollingSupport`, further scheduled discovery attempts SHALL be a no-op.

#### Scenario: Discovery fails once, then succeeds on a later attempt

- GIVEN a `heatpump` Thing whose first circuit-discovery attempt failed
- WHEN a later, automatically retried discovery attempt succeeds
- THEN the thing's dynamic channel groups are built
- AND regular polling starts
- AND the Thing status is set to `ONLINE`

#### Scenario: Further discovery attempts after success are a no-op

- GIVEN a `heatpump` Thing whose circuit discovery has already succeeded and started
  `ResourcePollingSupport`
- WHEN the scheduled discovery task runs again
- THEN no channels are rebuilt and `ResourcePollingSupport` is not reconstructed

### Requirement: Reaching ONLINE still triggers child discovery on the gateway bridge

The `gateway` bridge SHALL still trigger a child-thing discovery scan the first time its status
transitions to `ONLINE`, including when that transition happens with some (not all) of its bound
system resources in a failed/`UNDEF` state.

#### Scenario: Gateway reaches ONLINE with a partially failed first poll

- GIVEN a `gateway` bridge whose status has never been `ONLINE`
- WHEN its first poll cycle has at least one bound resource succeed and at least one bound
  resource fail
- THEN the Thing status transitions to `ONLINE`
- AND a child-thing discovery scan is triggered
