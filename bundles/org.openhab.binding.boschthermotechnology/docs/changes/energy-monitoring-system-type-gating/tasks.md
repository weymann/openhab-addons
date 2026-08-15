# Tasks: Energy-Monitoring Discovery Gated by System Type

## 1. `BoschThermotechnologyBindingConstants`

- [x] 1.1 Add `THING_TYPE_ENERGY_MONITORING_COMPRESSOR` (`energy-monitoring-compressor`) and
      `THING_TYPE_ENERGY_MONITORING_EHEATER` (`energy-monitoring-eheater`).
- [x] 1.2 Add channel ids: `CHANNEL_ENERGY_COMPRESSOR_CH_POWER`, `CHANNEL_ENERGY_COMPRESSOR_DHW_POWER`,
      `CHANNEL_ENERGY_COMPRESSOR_TOTAL_POWER`, `CHANNEL_ENERGY_EHEATER_CH_POWER`,
      `CHANNEL_ENERGY_EHEATER_DHW_POWER`, `CHANNEL_ENERGY_EHEATER_TOTAL_POWER`.
- [x] 1.3 Add `ResourcePaths` constants: `ENERGY_COMPRESSOR_CH_POWER`
      (`/recordings/heatSources/emon/ch/compressor`), `ENERGY_COMPRESSOR_DHW_POWER`
      (`/recordings/heatSources/emon/dhw/compressor`), `ENERGY_COMPRESSOR_TOTAL_POWER`
      (`/recordings/heatSources/emon/total/compressor`), `ENERGY_EHEATER_CH_POWER`
      (`/recordings/heatSources/emon/ch/eheater`), `ENERGY_EHEATER_DHW_POWER`
      (`/recordings/heatSources/emon/dhw/eheater`), `ENERGY_EHEATER_TOTAL_POWER`
      (`/recordings/heatSources/emon/total/eheater`), all with a TODO noting they are unconfirmed
      against a live gateway (same caveat as the existing `energy-monitoring` paths).
- [x] 1.4 Add `ResourcePaths` constants for the two system-type probes: `SYSTEM_TYPE`
      (`/system/type`) and `HEAT_SOURCE_TYPE` (`/heatSources/hs1/type`).

## 2. `discovery.SystemType` (new)

- [x] 2.1 New enum `SystemType { BOILER, HEAT_PUMP, UNKNOWN }` with license header, class Javadoc
      referencing ADR-010.

## 3. `discovery.SystemTypeDetector` (new)

- [x] 3.1 New class with one method, e.g. `SystemType detect(PointTApiClient, String accessToken,
      String gatewayId)`, implementing the probe-then-fallback algorithm from
      `specs/discovery/spec.md`.
- [x] 3.2 Recognize `/system/type` values: `"boiler"` -> `BOILER`; `"heatpump_single"`,
      `"heatpump_cascade"` -> `HEAT_PUMP`; anything else (including `"eHybrid"`, `"hybman"`,
      `"hybridBoiler"`, `"unknown"`) -> fall through to the `/heatSources/hs1/type` fallback.
- [x] 3.3 Recognize `/heatSources/hs1/type` fallback values: `"Heatpump"` -> `HEAT_PUMP`;
      `"OilBoiler"`, `"GasBoiler"`, `"unknownBoiler"` -> `BOILER`; anything else (including
      `"No_Appliance"`) -> `UNKNOWN`.
- [x] 3.4 If `/system/type` throws `PointTApiException` with HTTP 404, probe the fallback. Any
      other `PointTApiException` (including `PointTAuthException`) propagates - system-type
      detection does not swallow genuine API failures, it only treats "not found" as "try the
      fallback".
- [x] 3.5 If the fallback probe is also absent (404), return `UNKNOWN`.
- [x] 3.6 Log at `DEBUG` which probe resolved the system type (or that neither did), to aid future
      diagnosis the way the original 403 incident had to be diagnosed from scratch.

## 4. `ChildThingDiscoveryService`

- [x] 4.1 Add `THING_TYPE_ENERGY_MONITORING_COMPRESSOR`/`THING_TYPE_ENERGY_MONITORING_EHEATER` to
      the constructor's `Set.of(...)` of supported thing-types.
- [x] 4.2 In `startScan()`'s `hasHeatpump` branch: call `SystemTypeDetector.detect(...)` once, then
      propose `energy-monitoring` only for `BOILER`, both `energy-monitoring-compressor` and
      `energy-monitoring-eheater` only for `HEAT_PUMP`, nothing for `UNKNOWN` - per
      `specs/discovery/spec.md`.
- [x] 4.3 Update the class Javadoc paragraph describing the discovery signal per child thing-type -
      remove the now-incorrect "`energy-monitoring`... needs no probe of its own" claim, describe
      the system-type gating instead.

## 5. New handlers

- [x] 5.1 `EnergyMonitoringCompressorHandler` - copy of `EnergyMonitoringHandler`'s structure, three
      bindings (`CHANNEL_ENERGY_COMPRESSOR_CH_POWER`/`ENERGY_COMPRESSOR_CH_POWER`, DHW, Total),
      all via `StateMappers::power`.
- [x] 5.2 `EnergyMonitoringEHeaterHandler` - same structure, three bindings for the EHeater
      channels/paths.

## 6. `BoschThermotechnologyHandlerFactory`

- [x] 6.1 Import the two new handler classes.
- [x] 6.2 Add both new thing-types to `SUPPORTED_THING_TYPES_UIDS`.
- [x] 6.3 Add two `createHandler()` branches constructing the new handlers.
- [x] 6.4 Update the class Javadoc's "eight plain child handlers" list/count (now ten).

## 7. `thing-types.xml`

- [x] 7.1 Add `<thing-type id="energy-monitoring-compressor">` (three channels:
      `compressor-ch-power`, `compressor-dhw-power`, `compressor-total-power`), same
      `supported-bridge-type-refs`/`config-description` shape as `energy-monitoring`.
- [x] 7.2 Add `<thing-type id="energy-monitoring-eheater">` (three channels: `eheater-ch-power`,
      `eheater-dhw-power`, `eheater-total-power`), same shape.
- [x] 7.3 Add six new `<channel-type>` entries (`Number:Power`, read-only), each carrying the same
      "unconfirmed scalar vs. time-series" TODO the existing `energy-actual-ch-power` etc. carry.

## 8. Documentation

- [x] 8.1 Write ADR-010 documenting system-type detection, the boiler-only/heat-pump-only gating,
      the fail-closed choice for unknown system types, and the two-thing-types-vs-one-combined-
      thing-type decision (with alternatives considered).
- [x] 8.2 Update ADR-006's discovery table row for `energy-monitoring` (no longer "no separate
      probe") and add rows for the two new thing-types, referencing ADR-010 instead of duplicating
      it.

## 9. Tests (`$QA`, name after the scenarios in `specs/discovery/spec.md`)

- [x] 9.1 `SystemTypeDetectorTest` (new): one case per recognized `/system/type` value, one case
      for the `/heatSources/hs1/type` fallback (system/type 404), one case per recognized fallback
      value, one case where both probes are absent/unrecognized -> `UNKNOWN`, one case where
      `/system/type` throws a non-404 `PointTApiException` -> propagates without probing the
      fallback.
- [x] 9.2 `ChildThingDiscoveryServiceTest` (new - no test file exists for this class yet): cases
      for each scenario in `specs/discovery/spec.md` - boiler gateway proposes only
      `energy-monitoring`; heat-pump gateway proposes only the two new thing-types; unknown system
      type proposes none of the three but still proposes `heatpump` itself; existing non-energy
      discovery signals (`pv`, `pool`, etc.) unaffected.
- [x] 9.3 `EnergyMonitoringCompressorHandlerTest`/`EnergyMonitoringEHeaterHandlerTest`: three-line
      subclasses of `AbstractSimpleChildHandlerTest`, mirroring `EnergyMonitoringHandlerTest`.

---

_Stored at
`org.openhab.binding.boschthermotechnology/docs/changes/energy-monitoring-system-type-gating/tasks.md`._
