# Proposal: Energy-Monitoring Discovery Gated by System Type (Boiler vs. Heat Pump)

## Intent

`ChildThingDiscoveryService.startScan()` currently proposes `energy-monitoring` unconditionally
alongside `heatpump` (ADR-006: "proposed whenever `heatpump` is proposed - no separate probe,
since energy recordings require a heat source to exist"). This was live-verified wrong
(2026-08-15): a heat-pump gateway's `energy-monitoring` Thing polled
`/recordings/heatSources/actualCHPower`, which returned HTTP 403 - fixed as a symptom by
`per-resource-auth-error-isolation` (ADR-009), which stopped the 403 from taking the Thing
offline, but left the underlying cause unaddressed: that resource should never have been polled
for this gateway at all.

Decompiling the official MyBuderus Android app (`C:\Projects\APKs\MyBuderusApp`) confirmed why.
The app never requests `actualCHPower`/`actualDHWPower` for a K30/K40 gateway
(`ConnectKeyResourcesProvider`) in the first place - those paths belong exclusively to the
EMS2/Icom resource family (`ICOMResourcesProvider`), gated there on `SystemType.Boiler.EMS2`.
K30/K40 gateways use an entirely different, separate resource family instead
(`ConnectKeyResourcesProvider`), gated on `isBoiler()`/`isHeatPump()`/`isHybrid()`:

- Boiler: `Burner.*` + `Electricity.*` resources (fuel/electricity split by CH/DHW) - this
  binding's existing `energy-monitoring` thing-type already matches the _shape_ of this data
  (three power/energy channels), even though its exact resource paths
  (`actualCHPower`/`actualDHWPower`/`total/energyMonitoring/consumedEnergy`) were confirmed
  against an EMS2/Icom-family gateway, not a ConnectKey one - see Open Questions.
- Heat pump: `Compressor.*` + `EHeater.*` resources (compressor and electric-heater power, each
  split by CH/DHW/Total) - no burner data, since a heat pump has no burner. This binding has no
  equivalent today; a heat-pump gateway's energy data is simply unavailable.

This proposal (a) stops proposing `energy-monitoring` for heat-pump systems (fixing the 403 at
its root instead of only isolating it), and (b) adds two new thing-types,
`energy-monitoring-compressor` and `energy-monitoring-eheater`, proposed only for heat-pump
systems, so heat-pump owners (the user's own K40 hardware) keep an energy-monitoring feature
instead of losing it outright. The split into two thing-types (rather than one thing with six
channels) was chosen by the maintainer to mirror the app's own resource-family separation
(`Compressor.*` vs. `EHeater.*` are unrelated data sources that happen to share the same CH/DHW/
Total shape) - see the ADR-010 alternatives section for the trade-off against a single combined
thing-type.

Determining "is this gateway a boiler or a heat pump" requires a new discovery probe, since
nothing currently distinguishes them - `hasHeatpump` today only means "has at least one heating or
DHW circuit", true for both boilers and heat pumps alike. The app's own K30/K40 system-type
detection (`ConnectKeySystemDetectionProvider`) reads `/system/type` (matched against
`ApplianceSystemType` string values), falling back to `/heatSources/hs1/type`
(`HeatSourceType` string values) only if `/system/type` is missing or unrecognized. This proposal
replicates that same two-probe strategy.

## Scope

In scope:

- A new `SystemType` enum (`BOILER`, `HEAT_PUMP`, `UNKNOWN`) and a small detection helper in the
  `discovery` package, probing `/system/type` first and `/heatSources/hs1/type` as a fallback.
- `ChildThingDiscoveryService.startScan()`: `energy-monitoring` is proposed only when the detected
  `SystemType` is `BOILER`; `energy-monitoring-compressor` and `energy-monitoring-eheater` are
  proposed only when it is `HEAT_PUMP`; nothing energy-monitoring-related is proposed when it is
  `UNKNOWN` (fail-closed - confirmed with the maintainer, see Open Questions).
- Two new thing-types, `energy-monitoring-compressor` (channels: `compressor-ch-power`,
  `compressor-dhw-power`, `compressor-total-power`) and `energy-monitoring-eheater` (channels:
  `eheater-ch-power`, `eheater-dhw-power`, `eheater-total-power`), each following the exact same
  shape as the existing `energy-monitoring` thing-type (read-only `Number:Power` channels, one
  `ResourcePollingSupport`-backed handler, `SubThingConfiguration`).
- New `ResourcePaths` constants for the six new resource paths (`/recordings/heatSources/emon/
  {ch,dhw,total}/{compressor,eheater}`), plus `SYSTEM_TYPE` (`/system/type`) and
  `HEAT_SOURCE_TYPE` (`/heatSources/hs1/type`) for the new probes.
- `BoschThermotechnologyHandlerFactory`: two new thing-types registered, two new handler branches.
- Updating ADR-006's discovery table and the `ChildThingDiscoveryService` class Javadoc, which both
  currently state the now-incorrect "`energy-monitoring` needs no probe of its own" claim.

Out of scope:

- Hybrid systems (`SystemType.isHybrid()` in the app, corresponding to `/system/type` values
  `eHybrid`/`hybman`/`hybridBoiler`). The app's hybrid handling was not investigated - this
  proposal treats hybrid the same as `UNKNOWN` (nothing proposed) rather than guessing which of
  the two new thing-types, or the old one, would apply. A follow-up change can add hybrid support
  once its resource shape is confirmed.
- `Cooling`/`Pool` compressor variants (`Compressor.K30.Cooling`, `Compressor.K30.Pool`) that the
  app's `CONSUMPTIONS_LANDSCAPE`/`INFO_EXPORT` bulk types include alongside CH/DHW/Total. Only
  CH/DHW/Total are added for both new thing-types, matching the existing `energy-monitoring`
  thing-type's channel count; cooling and pool-heating energy are a separate, later feature.
- Any change to `EnergyMonitoringHandler`, `ResourcePollingSupport`, or the existing
  `energy-monitoring` thing-type's channels/paths themselves - it keeps exactly the resource paths
  and channels it has today, only its discovery _condition_ changes.
- Retrofitting system-type detection into any other discovery signal in
  `ChildThingDiscoveryService` (`pv`, `pool`, `ventilation-zone`, `zone-thermostat`, `ac-unit`) -
  none of those are known to need it.
- Value-shape confirmation of the six new resource paths (scalar vs. time series) against a live
  gateway - carries the same TODO caveat the existing `energy-monitoring` channels already have.

## Open Questions

Resolved directly with the maintainer during this change's design:

- **System-type probe path and fallback**: primary probe `/system/type` (matches the app's actual
  K30/K40-specific detection path, `ConnectKeySystemDetectionProvider` - initially considered
  `/heatSources/hs1/type` alone, which is the app's _other_, EMS2/Icom-oriented detection path,
  used by K30/K40 only as its own fallback). Fallback to `/heatSources/hs1/type` if `/system/type`
  is absent (404) or its value is unrecognized.
- **Fallback behavior if system type cannot be determined**: fail-closed - propose neither
  `energy-monitoring`, `energy-monitoring-compressor`, nor `energy-monitoring-eheater`, rather than
  guessing and risking a repeat of the original 403 incident.
- **Thing-type split**: two separate new thing-types (`energy-monitoring-compressor`,
  `energy-monitoring-eheater`), not one combined thing-type with six channels - mirrors the app's
  own `Compressor.*`/`EHeater.*` resource-family separation.

Still open, not blocking this change:

- Whether the existing `energy-monitoring` thing-type's resource paths
  (`actualCHPower`/`actualDHWPower`/`total/energyMonitoring/consumedEnergy`) are actually reachable
  and correct for a _boiler_ K30/K40 gateway, as opposed to only being confirmed against an
  EMS2/Icom-family gateway. This proposal narrows _when_ those paths are polled (boiler systems
  only) but does not re-verify the paths themselves - no boiler gateway trace has been captured in
  this project yet.

---

_Stored at
`org.openhab.binding.boschthermotechnology/docs/changes/energy-monitoring-system-type-gating/proposal.md`._
