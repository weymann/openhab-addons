# Tasks: Type-Aware Resource State Mapping

## 1. Resource-value plumbing

- [x] 1.1 Add a `ResourceValue(String type, JsonElement value)` record to
      `internal.handler.support`, pairing a resource's gateway-declared `type` with its raw JSON
      `value`.
- [x] 1.2 Change `ChannelResourceBinding.stateReader` from `Function<JsonElement, State>` to
      `Function<ResourceValue, State>` (both the record field and the `readOnly`/`readWrite`
      factory methods).
- [x] 1.3 Update `ResourcePollingSupport.poll()` to build a `ResourceValue` from
      `resource.type`/`resource.value` (defaulting a `null` `resource.type` to `""`) and pass it to
      `binding.stateReader()`, instead of passing the raw `JsonElement` directly.

## 2. `StateMappers`

- [x] 2.1 Update `temperature`, `minutes`, `hours`, `power`, `energy`, `count`, `rawString` to
      accept `ResourceValue` and read via `resource.value()` - no behavior change, they continue to
      ignore the declared type.
- [x] 2.2 Rewrite `onOff()`: keep the literal-JSON-boolean fast path; branch on `resource.type()`
      for `"stringValue"` (existing `ON_STRING_VALUES` vocabulary) and `"intValue"`/`"floatValue"`
      (existing zero-check); default case logs at `DEBUG` and returns `UnDefType.UNDEF`.
- [x] 2.3 Replace the now-resolved `TODO ($Dev): confirm whether booleans or 0/1 numbers` comment
      with one noting which type strings are confirmed live (`"stringValue"`, `"floatValue"`) vs.
      assumed by naming-pattern analogy (`"intValue"`, `"booleanValue"`).

## 3. `HeatpumpHandler`

- [x] 3.1 Update `toDhwOperationModeState(JsonElement)` to `toDhwOperationModeState(ResourceValue)`,
      reading via `resource.value().getAsString()` - no behavior change.
- [x] 3.2 Update its Javadoc/class comment if it references the old single-`JsonElement` reader
      shape.

## 4. Tests (`$QA`, name after the scenarios in `specs/channel-mapping/spec.md`)

- [x] 4.1 `StateMappersTest`: update every call site to construct and pass a `ResourceValue`; add a
      parameterized/dedicated case for the unrecognized-declared-type → `UNDEF` branch (Scenario
      "Unknown declared type does not throw and reports UNDEF").
- [x] 4.2 `HeatpumpHandlerTest`: update `toDhwOperationModeState(...)` call sites to pass a
      `ResourceValue`; update its `ResourceDto` type fixtures from the placeholder `"Float"` to the
      confirmed `"floatValue"`.
- [x] 4.3 `ResourcePollingSupportTest`: update its `ResourceDto` type fixtures from the placeholder
      `"String"` to the confirmed `"stringValue"` for consistency (no behavior change - the readers
      used there, `StateMappers::rawString` and a throwing test lambda, both ignore the declared
      type either way).
- [x] 4.4 `GatewayHandlerTest`, `ZoneThermostatHandlerTest`, `AbstractSimpleChildHandlerTest`:
      update their shared `ResourceDto` type fixture from `"Float"` to `"floatValue"` - these
      fixtures also feed each handler's `onOff`-bound channels (`awayMode`, `silentMode`,
      `childLock`, `pvEnabled`, `poolEnabled`); left as `"Float"` they would silently exercise the
      new unrecognized-type → `UNDEF` branch instead of the intended numeric branch.

## 5. Documentation

- [x] 5.1 Write ADR-008 documenting the `ResourceValue` design decision (vs. the alternatives
      considered), and which declared-type strings are confirmed vs. assumed.
- [x] 5.2 Update `ChannelResourceBinding`/`ResourcePollingSupport` Javadoc to describe the
      type-aware reader and reference ADR-008.

---

_Stored at `org.openhab.binding.boschthermotechnology/docs/changes/type-aware-resource-mapping/tasks.md`._
