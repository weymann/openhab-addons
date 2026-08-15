# Channel-Mapping Delta: Type-Aware Resource State Mapping

First spec written for the `channel-mapping` domain - all requirements below are `ADDED` relative
to `docs/specs/channel-mapping/spec.md` (which does not exist yet; created on archive of this
change).

## ADDED Requirements

### Requirement: Resource state mapping receives the gateway-declared value type

The binding SHALL pass the gateway-declared resource type string, together with the resource's raw
JSON value, to the channel's state-mapping function for every successfully polled resource.

#### Scenario: Mapping function receives both the declared type and the raw value

- GIVEN a bound channel whose resource has declared type `"stringValue"` and raw JSON value
  `"stop"`
- WHEN the resource is polled successfully
- THEN the channel's state-mapping function receives both the declared type `"stringValue"` and
  the raw value `"stop"`

### Requirement: On/off mapping is driven by the declared type, not the value's JSON shape

The binding SHALL map a resource's value to an ON/OFF channel state as follows: a literal JSON
boolean value maps directly to ON/OFF; a resource with declared type `"stringValue"` maps a known
on/off token (case-insensitive) to ON/OFF; a resource with declared type `"intValue"` or
`"floatValue"` maps zero to OFF and any other number to ON.

#### Scenario: String-typed instant-charge resource maps to OFF without throwing

- GIVEN a bound Switch channel whose resource has declared type `"stringValue"` and raw value
  `"stop"`
- WHEN the resource is polled
- THEN the channel state is `OFF`
- AND no exception is thrown

#### Scenario: String-typed resource with an "on" token maps to ON

- GIVEN a bound Switch channel whose resource has declared type `"stringValue"` and raw value
  `"start"`
- WHEN the resource is polled
- THEN the channel state is `ON`

#### Scenario: Numeric-typed resource maps zero to OFF and non-zero to ON

- GIVEN a bound Switch channel whose resource has declared type `"floatValue"` and raw value `0`
- WHEN the resource is polled
- THEN the channel state is `OFF`

### Requirement: An unrecognized declared type maps to UNDEF instead of guessing

The binding SHALL map an on/off resource whose declared type is neither a literal JSON boolean,
`"stringValue"`, `"intValue"`, nor `"floatValue"` to `UnDefType.UNDEF`, and SHALL log the
unrecognized type at `DEBUG` level, instead of attempting a numeric or string parse that could
throw.

#### Scenario: Unknown declared type does not throw and reports UNDEF

- GIVEN a bound Switch channel whose resource has an unrecognized declared type and a value that
  is not a literal JSON boolean
- WHEN the resource is polled
- THEN the channel state is `UnDefType.UNDEF`
- AND no exception is thrown
- AND a `DEBUG`-level log entry records the unrecognized type

---

_Stored at `org.openhab.binding.boschthermotechnology/docs/changes/type-aware-resource-mapping/specs/channel-mapping/spec.md`._
