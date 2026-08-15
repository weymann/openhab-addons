# Proposal: Type-Aware Resource State Mapping

## Intent

`StateMappers.onOff()` currently decides how to interpret a resource's raw JSON value by sniffing
its shape: a literal JSON boolean maps directly, anything else falls back to
`value.getAsInt() != 0`.

This was observed live (2026-08-15): `dhwCircuits/dhw1/charge` reports a **String** value
(`"start"`/`"stop"`), not a boolean or a number. `onOff()` did not recognize the string, fell
through to the numeric fallback, and `JsonElement.getAsInt()` threw an uncaught
`NumberFormatException` while parsing `"stop"`. That exception escaped
`ResourcePollingSupport.poll()`'s per-binding loop, killed the scheduled poll task, and left the
`heatpump` Thing stuck at `UNKNOWN` forever - `ThingStatus.ONLINE` is only reported after the loop
finishes, which it never did again.

A same-day hotfix (see `StateMappers.onOff()`'s current string-token handling) patched the
immediate crash by recognizing a small vocabulary of on/off string tokens before falling back to
the numeric parse. `ResourcePollingSupport.poll()` also gained a temporary
`catch (RuntimeException e)` per binding as a safety net, marked `TODO ($Release)` for removal once
every `stateReader()` is confirmed robust.

This proposal replaces the shape-guessing with the information the gateway already provides:
every resource envelope declares its own value type (`"type": "stringValue"`, `"type":
"floatValue"`, confirmed directly from a live-gateway `TRACE` log - see `ResourceDto.type`, already
deserialized but currently discarded by `ResourcePollingSupport.poll()`). Branching on this
gateway-declared type instead of the JSON value's shape removes the guesswork for the one mapping
function (`onOff()`) where it caused a real incident, and gives every future ambiguous mapping a
correct signal to use instead of another ad hoc vocabulary/fallback pair.

## Scope

In scope:

- `ChannelResourceBinding`'s `stateReader` receives the resource's gateway-declared `type` string
  alongside the raw JSON value (via a new `ResourceValue(type, value)` carrier), instead of the raw
  `JsonElement` alone.
- `StateMappers.onOff()` branches on the declared type: a literal JSON boolean still maps directly
  (fast path, unchanged); `"stringValue"` maps the existing on/off token vocabulary; `"intValue"`/
  `"floatValue"` maps zero as OFF and any other number as ON.
- An unrecognized/unconfirmed declared type maps to `UnDefType.UNDEF` with a `DEBUG` log, instead
  of attempting a parse that can throw - mirroring how `HeatpumpHandler.toDhwOperationModeState`
  already handles an unrecognized DHW operation-mode string.
- `HeatpumpHandler.toDhwOperationModeState` updated to the new reader signature (behavior
  unchanged - it already reads the value as a String unconditionally).
- Every other `StateMappers` method (`temperature`, `minutes`, `hours`, `power`, `energy`, `count`,
  `rawString`) updated to the same reader signature for interface consistency - no behavior change,
  they continue to read only the JSON value and ignore the declared type.

Out of scope:

- Making the numeric/string mappers (`temperature`, `minutes`, etc.) type-aware or
  type-validating - no incident has ever implicated them; only the signature changes, not the
  logic.
- Removing `ResourcePollingSupport.poll()`'s temporary `RuntimeException` catch - tracked
  separately (`TODO ($Release)`) as defense-in-depth against a _future_ `stateReader` bug this
  change cannot anticipate; this proposal does not depend on removing it.
- Confirming `"intValue"`/`"booleanValue"` as real gateway type strings - only `"stringValue"` and
  `"floatValue"` are confirmed from a live-gateway trace. The other two are included by
  naming-pattern analogy (`<jsonKind>Value`) and treated the same way ADR-007 treated its own
  unconfirmed assumptions: documented as such, not presented as verified.
- Parsing/using the resource envelope's `allowedValues` array to auto-detect which string token
  means "on" - out of scope; the on/off token vocabulary stays a small, explicit, hardcoded set.

## Open Questions

- Are `"intValue"`/`"booleanValue"` the gateway's actual type strings for numeric/boolean
  resources, or something else entirely? Unconfirmed - flag for verification the next time a live
  `TRACE` log surfaces one of these resource types, same as the still-open items in ADR-007.

---

_Stored at `org.openhab.binding.boschthermotechnology/docs/changes/type-aware-resource-mapping/proposal.md`._
