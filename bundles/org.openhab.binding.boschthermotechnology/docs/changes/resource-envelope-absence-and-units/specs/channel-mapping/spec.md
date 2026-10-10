# Channel Mapping Delta: List Payloads, Gateway-Declared Units and Silent Mode

Relative to `docs/changes/type-aware-resource-mapping/specs/channel-mapping/spec.md` (the most recent
statement of the `channel-mapping` domain's behavior - not yet archived into
`docs/specs/channel-mapping/spec.md` at the time this delta is written) and to ADR-013 for the
Number/Switch mapping rules.

## ADDED Requirements

### Requirement: List-based channels read every list shape the gateway uses

The list readers behind the `holiday-mode-active` and `notifications-active` channels SHALL count the
entries of a bare JSON array, of an object's `references` array and of an object's `values` array, and
SHALL ignore blank entries. The `holiday-mode-active` channel SHALL be ON only if at least one
non-blank entry is present.

#### Scenario: An inactive holiday mode reports OFF

- GIVEN `/holidayMode/activeModes` answers the envelope `{"type":"arrayData","values":[""]}`
- WHEN the channel is updated
- THEN `holiday-mode-active` is `OFF`

#### Scenario: An active holiday mode reports ON

- GIVEN `/holidayMode/activeModes` answers an envelope whose `values` array contains `hm1`
- WHEN the channel is updated
- THEN `holiday-mode-active` is `ON`

#### Scenario: An empty notification list reports zero

- GIVEN `/notifications` answers the envelope `{"type":"errorList","values":[]}`
- WHEN the channel is updated
- THEN `notifications-active` is `0`

#### Scenario: A resource that is not a list reports UNDEF

- GIVEN a list-based channel whose resource answers a scalar value
- WHEN the channel is updated
- THEN its state is `UNDEF`

### Requirement: Time values are converted from the unit the gateway declares

A time channel that publishes a quantity SHALL convert the value using the `unitOfMeasure` the
gateway declares for that resource, and SHALL report `UNDEF` when the declared unit is missing or not a
known time unit.

#### Scenario: Seconds are converted to hours

- GIVEN `/heatSources/workingTime/totalSystem` answers `value: 637131` with `unitOfMeasure: "s"`
- WHEN `working-time-total-system` is updated
- THEN its state is a quantity of approximately `177 h`

#### Scenario: Minutes stay minutes

- GIVEN `/heatingCircuits/hc1/boostRemainingTime` answers `value: 60` with `unitOfMeasure: "mins"`
- WHEN `boost-remaining-time` is updated
- THEN its state is a quantity of `60 min`

#### Scenario: An unknown declared unit reports UNDEF

- GIVEN a time resource that declares a unit the binding does not know
- WHEN the channel is updated
- THEN its state is `UNDEF`

### Requirement: Writing a quantity converts it into the resource's unit

A writable time channel SHALL convert an incoming quantity command into the unit that resource uses
before writing it; a plain number SHALL be written unchanged, interpreted as the resource's own unit.

#### Scenario: A command in a different unit is converted

- GIVEN a `boost-duration` channel whose resource counts in hours
- WHEN a `120 min` command is received
- THEN `2` is written

### Requirement: Silent mode reports every active mode as ON

The `silent-mode-enabled` channel SHALL be `OFF` only when the resource reports `off`, and `ON` for
`on` and `auto`, because the channel's item type cannot express three states.

#### Scenario: Automatic silent mode reports ON

- GIVEN `/system/silentMode/enabled` answers `"auto"`
- WHEN the channel is updated
- THEN `silent-mode-enabled` is `ON`

## MODIFIED Requirements

### Requirement: A resource without a payload reports NULL (previously: also when only `values` was present)

(Previously: a resource whose envelope carried only a `values` array was reported as `NULL`, because
only `value` and `references` were considered payload carriers.)

A resource without a `value`, without `references` and without `values` SHALL be reported as `NULL`.
