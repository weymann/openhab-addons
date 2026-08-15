# ADR-008: Type-Aware Resource State Mapping via `ResourceValue`

## Status

> Accepted

## Context

`StateMappers.onOff()` decided how to interpret a bound resource's raw JSON value by sniffing its
shape: a literal JSON boolean mapped directly, anything else fell back to `value.getAsInt() != 0`.

This caused a live incident (2026-08-15, see `docs/changes/type-aware-resource-mapping/proposal.md`
for the full trace analysis): `dhwCircuits/dhw1/charge` reports a **String** value
(`"start"`/`"stop"`), not a boolean or number. `onOff()` fell through to the numeric fallback,
`JsonElement.getAsInt()` threw `NumberFormatException` parsing `"stop"`, and that exception escaped
`ResourcePollingSupport.poll()`'s per-binding loop entirely - `ThingStatus.ONLINE` is only reported
after the loop finishes normally, so the `heatpump` Thing was stuck at `UNKNOWN` forever. A same-day
hotfix added a small hardcoded on/off token vocabulary before the numeric fallback, and a temporary
`catch (RuntimeException e)` safety net in `poll()` (`TODO ($Release)`, tracked separately).

The information needed to avoid guessing was already available and already being fetched: every
PointT resource envelope declares its own value type (confirmed live: `"type": "stringValue"` for
`dhw1/charge`, `"type": "floatValue"` for temperature-like resources - see the `TRACE` log in the
proposal). `ResourceDto.type` already deserializes this field, but `ResourcePollingSupport.poll()`
discarded it before calling a binding's `stateReader()`. `ChannelResourceBinding.stateReader` is
`Function<JsonElement, State>` - it has no way to receive the declared type even if `poll()` did
pass it along.

## Decision

Introduce a small carrier record, `ResourceValue(String type, JsonElement value)`, in
`internal.handler.support`. `ChannelResourceBinding.stateReader` changes from
`Function<JsonElement, State>` to `Function<ResourceValue, State>`; `ResourcePollingSupport.poll()`
builds one `ResourceValue` per successfully-fetched resource (defaulting a `null` `resource.type` to
`""`) and passes it to the reader instead of the bare `JsonElement`.

Every existing `StateMappers` method is updated to the new signature for interface consistency.
Only `onOff()` actually branches on `resource.type()`:

1. A literal JSON boolean value still maps directly (fast path, unchanged) - trusting the value's
   own shape when it is unambiguous costs nothing and needs no type lookup.
1. `"stringValue"` maps a small, explicit on/off token vocabulary (`on`, `start`, `true` → ON;
   anything else → OFF), case-insensitive.
1. `"intValue"` / `"floatValue"` maps zero to OFF, any other number to ON (the pre-incident
   fallback behavior, now reached deliberately instead of by default).
1. Any other declared type logs at `DEBUG` and returns `UnDefType.UNDEF` - mirroring how
   `HeatpumpHandler.toDhwOperationModeState` already handles an unrecognized DHW operation-mode
   string, instead of attempting a parse that can throw.

**Alternatives considered:**

- **`BiFunction<String, JsonElement, State>` directly on `ChannelResourceBinding`, no new type.**
  Fewer lines changed, but two positional parameters of type `String`/`JsonElement` are less
  self-documenting at every call site than named record accessors (`resource.type()`,
  `resource.value()`), and a third piece of context (e.g. `allowedValues`, if a future mapper needs
  it) would mean widening the functional interface's arity again everywhere it's used. Rejected in
  favor of the record for the same reason this codebase already prefers records for DTOs/value
  objects (`rules/java-coding-rules.md`).
- **Pass the full `ResourceDto` (id, type, writeable, value) to `stateReader`.** No new type needed
  at all - but `ResourceDto.value` is `@Nullable`, so every one of the eight `StateMappers` methods
  would need to repeat the same null-check `ResourcePollingSupport.poll()` already performs once
  before deciding between `UnDefType.NULL` and calling the reader. Rejected - it duplicates
  centralized null-handling into every mapper instead of keeping it in one place.
- **Only confirmed type strings, reject everything else as an error.** Considered treating
  `"intValue"`/`"booleanValue"` (unconfirmed, included by naming-pattern analogy only) as
  unrecognized too, forcing every non-`"stringValue"`/non-`"floatValue"` on/off resource to
  `UNDEF` until confirmed live. Rejected as needlessly conservative: the numeric branch's logic
  (`getAsInt() != 0`) is safe regardless of whether the type string is spelled exactly right, and a
  wrongly-UNDEF channel with no live gateway to test against would give worse feedback than
  documenting the assumption and moving on, consistent with how ADR-007 treated its own unconfirmed
  fields.

## Consequences

### Positive

- The exact failure class from the 2026-08-15 incident cannot recur: `onOff()` can no longer call
  `getAsInt()` on a value whose declared type says otherwise.
- Any future ambiguous resource mapping (not just on/off) can use `resource.type()` immediately,
  without another signature-widening refactor across all nine handlers.
- Unrecognized declared types degrade to `UNDEF` with a log line, matching the project's existing
  convention for unrecognized enum values (`toDhwOperationModeState`), rather than crashing or
  silently guessing.

### Negative

- Every `StateMappers` method's signature changed, even the seven that never had this bug
  (`temperature`, `minutes`, `hours`, `power`, `energy`, `count`, `rawString`) - pure churn for
  those, justified only by keeping one consistent functional-interface shape on
  `ChannelResourceBinding` rather than maintaining two.
- `"intValue"` and `"booleanValue"` are unconfirmed against a live gateway (only `"stringValue"` and
  `"floatValue"` are). If the gateway actually uses different spellings for those, the numeric
  branch of `onOff()` will not be reached for that resource and it will fall to the `UNDEF` default
  instead - a silent-but-safe degradation (no crash, matches the existing `UNDEF`-on-unknown
  pattern) rather than the old crash-on-guess failure mode, but still worth confirming against a
  future live trace per the proposal's Open Questions.
- `ResourcePollingSupport.poll()`'s temporary `RuntimeException` catch (added the same day as this
  incident) is not removed by this change - it remains as defense-in-depth for `stateReader` bugs
  this change does not anticipate, tracked separately for `$Release` removal.

## Diagram

```mermaid
classDiagram
    class ResourceValue {
        +type: String
        +value: JsonElement
    }
    class ChannelResourceBinding {
        +channelId: String
        +resourcePath: String
        +stateReader: Function~ResourceValue, State~
        +commandWriter: Function~Command, JsonElement~
    }
    class StateMappers {
        +onOff(ResourceValue) State
        +temperature(ResourceValue) State
        +rawString(ResourceValue) State
    }
    class ResourcePollingSupport {
        +poll() void
    }
    ResourcePollingSupport --> ResourceValue : builds from ResourceDto
    ResourcePollingSupport --> ChannelResourceBinding : reads stateReader
    ChannelResourceBinding --> StateMappers : method reference
    StateMappers ..> ResourceValue : reads type + value
```

---

_See `docs/changes/type-aware-resource-mapping/` for the full proposal, delta spec, and task
checklist this ADR was written for._
