# Discovery Delta: Energy-Monitoring Gated by System Type

First spec written for the `discovery` domain - all requirements below are `ADDED` relative to
`docs/specs/discovery/spec.md` (which does not exist yet; created on archive of this change).
ADR-006's discovery table remains the authoritative reference for every other child thing-type's
discovery signal (`pv`, `pool`, `ventilation-zone`, `zone-thermostat`, `ac-unit`, `heatpump`
itself) - unaffected by this delta.

## ADDED Requirements

### Requirement: Gateway system type is detected before proposing energy-monitoring thing-types

When a gateway reports at least one heating or DHW circuit (the existing `hasHeatpump` signal),
the binding SHALL determine whether that gateway's heat source is a boiler or a heat pump before
deciding which energy-monitoring thing-type(s), if any, to propose. Detection SHALL probe
`/system/type` first; if that resource is absent (HTTP 404) or its value does not match a known
boiler/heat-pump indicator, the binding SHALL probe `/heatSources/hs1/type` as a fallback. If
neither probe yields a recognized boiler or heat-pump indicator, the system type SHALL be treated
as unknown.

#### Scenario: /system/type reports a boiler system

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN `/system/type` resolves to a value recognized as a boiler system (e.g. `"boiler"`)
- THEN the gateway's system type is determined to be boiler
- AND `/heatSources/hs1/type` is not probed

#### Scenario: /system/type reports a heat-pump system

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN `/system/type` resolves to a value recognized as a heat-pump system (e.g.
  `"heatpump_single"` or `"heatpump_cascade"`)
- THEN the gateway's system type is determined to be heat pump
- AND `/heatSources/hs1/type` is not probed

#### Scenario: /system/type absent falls back to /heatSources/hs1/type

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN `/system/type` is absent (HTTP 404)
- THEN `/heatSources/hs1/type` is probed
- AND the gateway's system type is determined from its value using the same boiler/heat-pump
  recognition rules

#### Scenario: Neither probe yields a recognized system type

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN both `/system/type` and the `/heatSources/hs1/type` fallback are absent, or neither value
  is recognized as a boiler or heat-pump indicator
- THEN the gateway's system type is determined to be unknown

### Requirement: energy-monitoring is proposed only for boiler systems

The binding SHALL propose `energy-monitoring` only when the gateway's detected system type is
boiler. It SHALL NOT propose `energy-monitoring` when the system type is heat pump or unknown.

(Previously: `energy-monitoring` was proposed unconditionally whenever `heatpump` was proposed -
see ADR-006, corrected by this delta.)

#### Scenario: energy-monitoring proposed for a boiler gateway

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN the gateway's detected system type is boiler
- THEN `energy-monitoring` is proposed as a child thing

#### Scenario: energy-monitoring not proposed for a heat-pump gateway

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN the gateway's detected system type is heat pump
- THEN `energy-monitoring` is not proposed as a child thing

### Requirement: energy-monitoring-compressor and energy-monitoring-eheater are proposed only for heat-pump systems

The binding SHALL propose both `energy-monitoring-compressor` and `energy-monitoring-eheater` when
the gateway's detected system type is heat pump. It SHALL NOT propose either when the system type
is boiler or unknown.

#### Scenario: Compressor and EHeater energy-monitoring proposed for a heat-pump gateway

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN the gateway's detected system type is heat pump
- THEN `energy-monitoring-compressor` is proposed as a child thing
- AND `energy-monitoring-eheater` is proposed as a child thing

#### Scenario: Compressor and EHeater energy-monitoring not proposed for a boiler gateway

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN the gateway's detected system type is boiler
- THEN `energy-monitoring-compressor` is not proposed as a child thing
- AND `energy-monitoring-eheater` is not proposed as a child thing

### Requirement: No energy-monitoring thing-type is proposed when the system type is unknown

The binding SHALL NOT propose `energy-monitoring`, `energy-monitoring-compressor`, or
`energy-monitoring-eheater` when the gateway's system type cannot be determined. This is a
deliberate fail-closed choice, confirmed with the maintainer: a wrong guess would repeat the
original incident (a heat-pump gateway polling boiler-only resources and receiving HTTP 403).

#### Scenario: No energy-monitoring thing-type proposed when system type is unknown

- GIVEN a gateway with at least one heating or DHW circuit
- WHEN the gateway's detected system type is unknown
- THEN `energy-monitoring` is not proposed as a child thing
- AND `energy-monitoring-compressor` is not proposed as a child thing
- AND `energy-monitoring-eheater` is not proposed as a child thing
- AND `heatpump` is still proposed as a child thing (unaffected - system-type detection only gates
  the energy-monitoring thing-types)

---

_Stored at
`org.openhab.binding.boschthermotechnology/docs/changes/energy-monitoring-system-type-gating/specs/discovery/spec.md`._
