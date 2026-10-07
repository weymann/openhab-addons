# ADR-010: Energy-Monitoring Discovery Gated by System Type, Split into Boiler/Compressor/EHeater Thing-Types

## Status

> Accepted

## Context

ADR-006 decided `energy-monitoring` needs "no separate probe" and is proposed unconditionally
whenever `heatpump` is proposed, on the assumption that any gateway with a heating/DHW circuit has
energy recordings available at the same three resource paths
(`actualCHPower`/`actualDHWPower`/`total/energyMonitoring/consumedEnergy`). This was live-verified
wrong (2026-08-15, see `docs/changes/per-resource-auth-error-isolation/proposal.md` for the
original incident write-up): a heat-pump gateway's `energy-monitoring` Thing received HTTP 403 on
`actualCHPower`. ADR-009 stopped that 403 from taking the whole Thing offline, but the resource
was still being polled every cycle for no reason - the wrong fix location, treating a design gap
as a resilience problem.

Decompiling the official MyBuderus Android app (`C:\Projects\APKs\MyBuderusApp`) explained the gap
fully. The app has two entirely separate energy-recording resource families, chosen per gateway
via `SharedEMONProvider.getBulkEmonForInterval()`:

- **EMS2/Icom family** (`ICOMResourcesProvider`) - includes `actualCHPower`/`actualDHWPower` only
  when the detected `SystemType` is `instanceof SystemType.Boiler.EMS2`. This is the family this
  binding's existing `energy-monitoring` thing-type already matches.
- **ConnectKey family** (`ConnectKeyResourcesProvider`), used for K30/K40 gateways specifically
  (the user's own hardware) - dispatches on `isBoiler()`/`isHeatPump()`/`isHybrid()`, using
  entirely different resource identifiers and REST paths:
  - Boiler: `Burner.*` (fuel) + `Electricity.*`, e.g. `/recordings/heatSources/emon/ch/burner`.
  - Heat pump: `Compressor.*` + `EHeater.*` (electric heater), e.g.
    `/recordings/heatSources/emon/ch/compressor`, `/recordings/heatSources/emon/ch/eheater`. No
    burner data - a heat pump has no burner.

Neither family is gated by "has a heating/DHW circuit" alone; both require knowing boiler vs. heat
pump first. The app determines this via `ConnectKeySystemDetectionProvider`, which probes
`/system/type` (matched against `ApplianceSystemType` string values), falling back to
`/heatSources/hs1/type` (`HeatSourceType` string values, the _other_ detection path, normally used
by the EMS2/Icom family) only if `/system/type` is missing or unrecognized.

## Decision

1. A new `SystemType` enum (`BOILER`, `HEAT_PUMP`, `UNKNOWN`) and `SystemTypeDetector` class
   (`discovery` package) replicate the app's two-probe strategy: try `/system/type` first
   (`"boiler"` -> `BOILER`; `"heatpump_single"`/`"heatpump_cascade"` -> `HEAT_PUMP`), fall back to
   `/heatSources/hs1/type` if `/system/type` is absent (HTTP 404) or unrecognized
   (`"Heatpump"` -> `HEAT_PUMP`; `"OilBoiler"`/`"GasBoiler"`/`"unknownBoiler"` -> `BOILER`),
   `UNKNOWN` if neither probe yields a recognized value.
1. `ChildThingDiscoveryService.startScan()` calls `SystemTypeDetector` once per gateway that has a
   heating/DHW circuit, and proposes: `energy-monitoring` only for `BOILER`; both
   `energy-monitoring-compressor` and `energy-monitoring-eheater` only for `HEAT_PUMP`; nothing
   energy-monitoring-related for `UNKNOWN` (fail-closed - confirmed with the maintainer, a wrong
   guess would repeat the original incident).
1. Two new thing-types, `energy-monitoring-compressor` and `energy-monitoring-eheater`, each with
   three read-only `Number:Power` channels (CH/DHW/Total), mirror `energy-monitoring`'s existing
   shape and handler pattern exactly (`SubThingConfiguration`, `ResourcePollingSupport`,
   `StateMappers::power`) - only the resource paths and channel names differ.
1. The existing `energy-monitoring` thing-type is unchanged - same channels, same resource paths.
   Only the _condition_ under which it is proposed changes.

**Alternatives considered:**

1. **One combined thing-type for heat-pump energy data, with six channels
   (compressor-\*/eheater-\*) instead of two separate thing-types.** Rejected per the maintainer's
   explicit choice: `Compressor.*` and `EHeater.*` are unrelated data sources in the app (a heat
   pump with no electric backup heater would simply never populate the EHeater channels) that only
   coincidentally share the same CH/DHW/Total shape; splitting them mirrors the app's own resource-
   family separation and lets a user with no electric backup heater skip adding that thing
   entirely, rather than getting a thing half of whose channels are permanently `UNDEF`.
1. **Keep `energy-monitoring` proposed unconditionally, but have `EnergyMonitoringHandler` itself
   skip polling `actualCHPower`/`actualDHWPower` on a 403 after the first failure (client-side
   backoff).** Rejected: this treats the symptom (repeated 403s) rather than the cause (this
   binding asking a heat-pump gateway for boiler-only data at all), and still leaves heat-pump
   owners with a thing that reports nothing useful instead of the two new thing-types that report
   their actual energy data.
1. **Use `GatewayDto.deviceType` (already present in the DTO, confirmed unused - see ADR-006)
   instead of a dedicated probe.** Rejected: `deviceType` was explicitly left unused by ADR-006
   because its value shape was never confirmed by either reverse-engineering source this project
   is based on; `/system/type` and `/heatSources/hs1/type` are both confirmed via direct
   decompilation of the app's own detection logic, a stronger basis than an untested field.
1. **Probe `/heatSources/hs1/type` first (matches this binding's already-confirmed flat
   `/heatSources/...` path _style_), falling back to `/system/type`.** Rejected after further
   investigation: the app's own K30/K40-specific detection code (`ConnectKeySystemDetectionProvider`,
   the code path that actually applies to the user's K40 hardware) prefers `/system/type` and only
   falls back to `/heatSources/hs1/type` when that is ambiguous - matching the app's priority order
   for this gateway family, rather than this binding's unrelated path-style convention for other
   heat-source metrics, is the more faithful replication.

## Consequences

### Positive

- Fixes the 403 at its actual cause: a heat-pump gateway's `energy-monitoring` Thing is no longer
  created at all, instead of being created and then generating a permission error every poll
  cycle (previously only silenced, not eliminated, by ADR-009).
- Heat-pump owners (including the user's own K40 hardware) gain real energy-monitoring data via
  the two new thing-types, instead of losing the feature outright.
- The two-probe detection strategy and value mappings are traceable directly to decompiled app
  code, not guessed - reduces the risk of another live-trace-driven bug report for this feature
  area.

### Negative

- Adds a new discovery-time API call (`/system/type`, sometimes also `/heatSources/hs1/type`) to
  every scan of a gateway that has a heating/DHW circuit - a small, one-time-per-scan cost, not a
  per-poll-cycle one.
- The existing `energy-monitoring` thing-type's resource paths were confirmed against an
  EMS2/Icom-family gateway, not a K30/K40 (ConnectKey) one - this change narrows _when_ those
  paths are polled to boiler systems, but does not itself re-verify they are correct for a K30/K40
  boiler. Remains an open question (see the proposal's Open Questions section) until a boiler K30/
  K40 gateway trace is captured.
- Hybrid systems (`isHybrid()` in the app) are treated as `UNKNOWN` (nothing proposed) rather than
  supported - deferred until the app's hybrid handling is investigated.
- `Cooling`/`Pool` compressor variants the app also exposes are not included in
  `energy-monitoring-compressor` - only CH/DHW/Total, matching the existing thing-type's channel
  count. A user with heat-pump-driven pool heating or active cooling will not see that energy data
  yet.

## Diagram

```mermaid
sequenceDiagram
    participant CTD as ChildThingDiscoveryService
    participant STD as SystemTypeDetector
    participant API as PointTApiClient
    participant GW as PointT API

    CTD->>CTD: hasHeatpump == true
    CTD->>STD: detect(accessToken, gatewayId)
    STD->>API: getResource(/system/type)
    API->>GW: GET .../system/type
    GW-->>API: HTTP 200, value="heatpump_single"
    API-->>STD: ResourceDto
    STD-->>CTD: SystemType.HEAT_PUMP
    CTD->>CTD: propose energy-monitoring-compressor, energy-monitoring-eheater
    Note over CTD: energy-monitoring (boiler-only) is NOT proposed
```

---

_See `docs/changes/energy-monitoring-system-type-gating/` for the full proposal, delta spec, and
task checklist this ADR was written for. Builds on ADR-006 (discovery algorithm) and ADR-009
(the incident this change's root cause was first only partially fixed by)._

_Amended by ADR-012: the compressor/e-heater things are additionally gated by a probe of their own recording resource._
