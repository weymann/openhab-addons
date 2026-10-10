# Polling Delta: Resource Absence, Payload Envelope and Unsupported Resources

Relative to `docs/changes/per-resource-auth-error-isolation/specs/polling/spec.md` (the most recent
statement of the `polling` domain's behavior - not yet archived into `docs/specs/polling/spec.md` at
the time this delta is written; all earlier deltas of that domain apply unchanged where this one does
not modify them).

## ADDED Requirements

### Requirement: Payload resolution order for a fetched resource

The binding SHALL read a fetched resource's payload from `value` if it is present, otherwise from
`references`, otherwise from `values`, and SHALL report `NULL` only when none of the three is present.

#### Scenario: A list resource that carries `values` is not reported as NULL

- GIVEN a bound list resource whose response envelope has no `value` and no `references` but a
  `values` array
- WHEN the resource is polled
- THEN that channel's reader receives the `values` array instead of `NULL`

### Requirement: An answered HTTP 404 is an absent resource, not a failure

A bound resource that the gateway answers with HTTP 404 SHALL NOT be treated as a communication
failure: it SHALL NOT contribute a failure message to the Thing status, and SHALL set its channel to
`UNDEF`.

#### Scenario: A resource absent for one cycle does not produce a failure message

- GIVEN a poll cycle in which one bound resource answers HTTP 404 and another one answers HTTP 200
- WHEN the cycle completes
- THEN the 404 channel is `UNDEF`
- AND the Thing is `ONLINE` without a communication-error description

#### Scenario: An answered 404 keeps the Thing ONLINE

- GIVEN a poll cycle in which every bound resource answers HTTP 404
- WHEN the cycle completes
- THEN the Thing is `ONLINE`, because the gateway answered and is reachable

### Requirement: Resources that legitimately disappear

A binding SHALL be able to declare that a bound resource may be absent in a given cycle (for example
a remaining-time resource that only exists while its process runs). Such a resource SHALL keep being
polled after a 404.

#### Scenario: An optional resource is polled again after a 404

- GIVEN a binding whose resource is declared as optionally absent
- WHEN its first three poll cycles all answer HTTP 404
- THEN the resource is fetched in a fourth cycle as well

### Requirement: Resources the gateway does not support stop being polled

A bound resource that is not declared as optionally absent and that answers HTTP 404 in three
consecutive poll cycles SHALL be treated as unsupported by this gateway: it SHALL NOT be fetched in
later cycles, its channel SHALL be `UNDEF`, and the decision SHALL be logged once at `INFO` with the
resource path. A successful fetch SHALL reset the consecutive-404 count.

#### Scenario: A permanently absent resource is fetched three times and then no more

- GIVEN a bound resource that is not declared as optionally absent
- WHEN four poll cycles run and every fetch of that resource answers HTTP 404
- THEN the resource was fetched exactly three times
- AND its channel is `UNDEF` after the fourth cycle

#### Scenario: A transient 404 does not disable a resource permanently

- GIVEN a bound resource that is not declared as optionally absent
- WHEN two cycles answer HTTP 404 and the third answers HTTP 200
- THEN the resource is still fetched in the fourth cycle
- AND its channel carries the value of the successful fetch

### Requirement: Commands for an unsupported channel are ignored

A command for a channel whose resource is known to be unsupported SHALL NOT be sent to the gateway.

#### Scenario: Switching an unsupported resource writes nothing

- GIVEN a channel whose resource was marked unsupported after consecutive 404s
- WHEN a command is received for that channel
- THEN no write request is sent

## MODIFIED Requirements

### Requirement: The Thing status reflects whether the gateway responded in this cycle

(Previously: "At least one binding succeeding keeps the Thing ONLINE" - only a fetched resource with
a usable payload counted as a success, so a cycle in which every resource answered HTTP 404 pushed
the Thing `OFFLINE` with `COMMUNICATION_ERROR` even though the gateway was reachable.)

`ResourcePollingSupport.poll()` SHALL set the Thing `ONLINE` when at least one binding produced a
response from the gateway in that cycle - a usable payload or a definitive HTTP 404 - and SHALL set it
`OFFLINE` with `COMMUNICATION_ERROR` only when no binding got any response. Bindings already known to
be unsupported are not fetched and therefore do not count.

#### Scenario: Every resource answering 404 does not push the Thing OFFLINE

- GIVEN a Thing whose only bound resource answers HTTP 404
- WHEN the poll cycle completes
- THEN the Thing status is `ONLINE`

#### Scenario: Every resource failing with a server error still sets the Thing OFFLINE

- GIVEN a Thing with multiple bound resources
- WHEN every bound resource fails with HTTP 504
- THEN the Thing status is `OFFLINE` with detail `COMMUNICATION_ERROR`
