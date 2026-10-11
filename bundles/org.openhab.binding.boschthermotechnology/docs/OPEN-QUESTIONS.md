# Open Questions: Unconfirmed Assumptions Against a Live Gateway

This binding was built from two reverse-engineering sources (`buderus-reverse.md`,
`myapp-api-analysis.md`) that document endpoints and their purpose but not always the exact
response schema. Every place where a schema was guessed instead of confirmed carries an inline
`TODO ($Dev)` in the code, i18n properties, or `thing-types.xml`. This document is the single
consolidated list of those TODOs, their current status, and - for anything still open - exactly
what TRACE-level evidence from a real gateway would close it.

Update this file whenever a TODO above is resolved or a new one is added; do not let it drift out
of sync with the inline TODOs it tracks.

`myapp-api-analysis.md` and `buderus-reverse.md` (both at `C:\Projects\buderus-main\`, not inside
this binding project) are the two reverse-engineering source documents cited throughout the code
and ADRs. As of a full re-read on 2026-07-31: `myapp-api-analysis.md` catalogues ~232 read and 106
write **endpoint paths** extracted from the decompiled MyBuderus app's Retrofit service interfaces -
it confirms a given resource path _exists_, but does not describe the decompiled response-model
classes, so it generally cannot answer the "what shape/enum does this value have" questions below.
One partial exception is noted where it applies. It also contains no `SystemType`, `WaterSoftener`,
or `PointtConstants` reference at all, despite ADR-005/ADR-006 citing exactly that as their source
for the `water-softener`/`ac-unit` discovery signal - see the correction notes added to both ADRs
and the water-softener entry below.

---

## Resolved

| # | Item | Resolved | Evidence |
|---|---|---|---|
| 1 | `GET /gateways/` list entry field is `deviceId`, not `id` | 2026-07-31 | Live `TRACE` log: `body=[{"deviceId":"...","deviceType":"k40"}]`. See [ADR-007](ADR/007-gateway-list-and-refenum-response-shapes-confirmed.md). |
| 2 | `heatingCircuits` list response is a `refEnum` object with a `references` array, not a bare array | 2026-07-31 | Live `TRACE` log: `body={"id":"/heatingCircuits","type":"refEnum","references":[{"id":"/heatingCircuits/hc1","uri":"..."}]}`, seen from both `ChildThingDiscoveryService` and `HeatpumpHandler`. See [ADR-007](ADR/007-gateway-list-and-refenum-response-shapes-confirmed.md). |
| 3 | `BoschThermotechnologyHandlerFactory` constructor-based `@Reference`/`@Activate` injection may need a newer bnd/SCR version than this bundle's inherited parent `pom.xml` provides | 2026-07-31 | The generated `target/classes/OSGI-INF/....BoschThermotechnologyHandlerFactory.xml` component descriptor (built after the current source) correctly declares `init="2"` with both constructor parameters wired as SCR v1.4.0 `<reference parameter="...">` elements - constructor injection compiles and wires correctly, no field-based fallback needed. |
| 4 | `holidayMode/activeModes` and `notifications` are `refEnum` resources carrying `references` | 2026-10-09 | **Wrong assumption, corrected.** Live `TRACE`: `/holidayMode/activeModes` answers `{"type":"arrayData","allowedValues":["","hm1",...],"values":[""]}` and `/notifications` answers `{"type":"errorList","values":[]}` - both carry `values`, neither carries `references`. With only `value`/`references` modelled, both channels were published as `NULL` although the gateway answered 200. Fixed by ADR-014. |
| 5 | `heatSources/workingTime/totalSystem` unit is hours | 2026-10-09 | **Wrong assumption, corrected.** Live `TRACE`: the resource declares `unitOfMeasure:"s"` with `value:637131`, so the channel showed `637131 h` instead of approximately `177 h`. Fixed by ADR-014 (the reader converts the declared unit). |
| 6 | Boost duration/remaining time units | 2026-10-09 | Live `TRACE`: `heatingCircuits/hc1/boostDuration` declares `unitOfMeasure:"hours"` (`minValue:1`, `maxValue:8`), `boostRemainingTime` declares `"mins"` and only exists while the boost runs (HTTP 404 with the boost off). Both channels are `Number:Time` since ADR-014. |
| 7 | `system/sensors/temperatures/outdoor_t1` and `system/awayMode/enabled` stay `NULL` | 2026-10-09 | The 2026-10-09 capture shows both answering `value` (`12.3` and `"off"`) - the earlier `NULL` report came from a phase in which the whole gateway answered HTTP 504. |
| 8 | `heatSources/chStatus` is the wrong path on a heat pump | 2026-10-10 | **Path confirmed correct, device simply has no such resource.** The decompiled app's `PointtService.getCentralHeatingStatus()` requests exactly `@GET("gateways/{gatewayId}/resource/heatSources/chStatus")` (`StringValue`, wire values `"on"`/`"off"`), and the app itself degrades gracefully on failure (`onErrorReturnItem(ActiveSystemFeature.None)`). No `hs1`/alternative leaf exists in the app. The 404 observed on this gateway is therefore a device fact; ADR-014 reports `UNDEF` and logs it once. |
| 9 | DHW charge remaining time resource unknown | 2026-10-10 | **Exists.** The app's `PointtService.getExtraDhwRemainingTime()` requests `@GET("gateways/{gatewayId}/resource{circuitId}/chargeRemainingTime")` (`FloatValue`) next to `chargeDuration`/`singleChargeSetpoint`/`charge`. Implemented as `dhw-circuit-<id>#charge-remaining-time` by ADR-014. |
| 10 | Write value shape of `silent-mode-enabled`, pool and PV | 2026-10-10 | **Confirmed as String, not JSON boolean.** Every on/off write in the app's `PointtService` takes a `PutStringModel` (`{"value":"..."}`): `system/silentMode/enabled`, `pool/enabled`, `pv/enable` (plus away mode, `charge`, `reduceTempOnAlarm`). Wire values come from `SilentMode` (`"on"`/`"off"`/`"auto"`), `ReduceTempOnAlarm` (`"on"`/`"off"`), `isOn() ? "on" : "off"` (pool) and `ExtensionsKt.toOnOff()` (PV). Changed to `onOffTokens("on","off")` by ADR-014. |
| 11 | `dhwCircuits/{id}/charge` and `reduceTempOnAlarm` write tokens | 2026-10-10 | **Confirmed.** Both are `PutStringModel` writes in the app; `charge` uses `"start"`/`"stop"` and `reduceTempOnAlarm` uses `"on"`/`"off"` - exactly the tokens ADR-011 introduced from the reference implementation. |

---

## Open — Blocked on Live-Gateway Data

Everything below needs a `TRACE`-level log excerpt (`org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient` at `TRACE`) captured while the relevant subsystem is actually present and active, the same way items 1 and 2 above were resolved. Several of these only apply if the gateway in question actually has that subsystem (PV, AC, ventilation, water softener, a cascade heat source) - if you don't own that hardware, these will likely stay open indefinitely and that is fine.

### Reported 2026-10-06 (heat pump, forum) - see ADR-011/ADR-012

- **`outdoor-temperature` and `away-mode-enabled` stay `NULL`** (`GET resource/system/sensors/temperatures/outdoor_t1`, `GET resource/system/awayMode/enabled`) - the gateway answers successfully but the envelope has no `value`. Needed: the `DEBUG` line `answered without a 'value' ... raw body=...` from `PointTApiClient`, or a `TRACE` capture of both GETs. Candidate alternative for the outdoor temperature (unverified): `recordings/system/sensors/temperatures/outdoor_t1`. _Resolved by the 2026-10-09 capture: both resources answer `value` - see Resolved #7._
- **Write value shape of the zone thermostat child lock** - the only on/off write left unconfirmed: still sent as a JSON boolean via `CommandWriters.onOff`. `PointtService` has no `childLock` endpoint at all, so there is no app evidence to copy. Every other on/off resource turned out to be a `PutStringModel` String write (`"on"`/`"off"`), so this one probably is too. Needed: a `TRACE` capture of the GET (declared `type`, value) and of the PUT/read-back after switching it in the vendor app and in openHAB.
- **Absent electric heater** - which HTTP status does `recordings/heatSources/emon/total/eheater` answer on a pump without one? ADR-012 treats any non-2xx as "absent"; the `optional probe` `DEBUG` lines show the real status.

### Number/Switch mapping (ADR-013)

- **`season-optimizer-mode`** - wire spelling of `auto/idle/heating/cooling` unverified (names from the app). Unknown values appear as INFO log and `UNDEF`.
- **`ac-operation-mode`, `ac-fan-speed`** - values come from the vendor's other backend, not confirmed for PointT.
- **`away-mode-enabled`** - `on`/`off` token taken from the app and now confirmed by the decompiled app (`system/awayMode/enabled` is a `PutStringModel` write, the value being the lower-cased `AwayMode` enum); the read side answered `"off"` in the 2026-10-09 capture.
- **`pv-inverter-info`** stays String (no known value set).

---

### Heat source status and metering

- **`heat-source-ch-status`** (`GET resource/heatSources/chStatus`) - **the resource itself is missing on a heat pump**: the 2026-10-09 capture answers HTTP 404 in every poll cycle, also while the heating is running, while every neighbouring `heatSources/*` resource answers 200. Since ADR-014 the channel reports `UNDEF`, is logged once at `INFO` and is no longer polled. Needed: a capture showing which resource reports the central-heating/burner status on a `heatpump_single` - candidates are a different leaf name or the `heatSources/hs1/*` sub-id form. Source: `thing-types.xml` channel-type `heat-source-ch-status`, `BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_CH_STATUS`. **Diagnostic added (2026-10-10):** on every Thing start `HeatpumpHandler` reads the paths in `ResourcePaths.HEAT_SOURCE_STATUS_PROBE_CANDIDATES` once and logs one `INFO` line each (`Heat-source probe <path>: present, type=..., unit=..., value=...` or `absent (HTTP 404)`). Please capture those lines from a K40 while the heating is running and again while idle; the candidate whose value changes is the replacement source for `ch-status`. **App evidence (2026-10-10):** of these candidates, the vendor app's `PointtService` defines `activefailure` (`StringValue`), `actualHeatDemand` (`ArrayData`), `actualModulation` (`FloatValue`), `additionalHeater/operationMode` (`StringValue`), `chStatus` (`StringValue`, `"on"`/`"off"`), `hs{heatSource}/defrostActive` (`StringValue`) and `systemPressure` (`FloatValue`) - and it uses **only** `chStatus` as the central-heating on/off signal, tolerating its 404 (`onErrorReturnItem`). The remaining candidates (`emStatus`, `standbyMode`, `currentEmergencyMode`, `heatSources/info`) are other status enums with different semantics, and `compressor/status` is not a CH-status replacement but a richer, separate live state (see the `compressor-status` channel below). A replacement leaf for `ch-status` is therefore unlikely to exist; the probe lines are still the cheapest way to be sure on the device. **`compressor-status` channel added (2026-10-10):** the app reads `/heatSources/compressor/status` for its "My Heat Pump" overview (8-value `CompressorStatus` enum), so the binding now exposes it as `heat-source-<n>#compressor-status` (Number with options, read-only). On a heat pump that channel carries the "what is it doing right now" information that `ch-status` cannot provide. **Probe outcome (2026-10-10, K40 heat pump, idle/standby):** the diagnostic ran and produced two `INFO` lines, and the result rules the whole candidate family out rather than confirming a replacement. `/heatSources/hs1/chStatus` and `/heatSources/hs1/compressor/status` answer **HTTP 403** (`User is unauthorized to access this resource`), while `/heatSources/hs1/type` and `/heatSources/hs1/numberOfStarts` answer **200 on the very same device at the very same moment** - so the `hs1` sub-id form is a real resource family and the 403 is not a mistyped path. `/heatSources/hs1/defrostActive` and `/heatSources/hs1/activefailure` answer 404, `/heatSources/chStatus` still answers 404 in every cycle. Neither the plain nor the `hs1` form of `chStatus` therefore serves a central-heating status on this `heatpump_single`; `ch-status` staying `UNDEF` is the final state for this hardware, not a missing capture. Note the asymmetry worth remembering: `heatSources/compressor/status` answers 200 while `heatSources/hs1/compressor/status` answers 403. Because a 403 is now treated as definitive too, these paths no longer cost a request per cycle - see [ADR-015](ADR/015-http-403-as-definitive-resource-answer.md). **Still open:** the capture above is a standby window (outdoor ~10.3 C, supply/return 33.x/32.6 C, compressor `off`, `numberOfStarts` constant at 258, `workingTime/totalSystem` constant at 655825 s), so the original request stands in reduced form: probe lines from a K40 **while the heating is actually running**, to confirm no candidate changes with the compressor on.
- **`heat-source-boost-temperature`** (`GET resource/heatingCircuits/{id}/boostTemperature`) - same class of finding as `chStatus`: HTTP 404 in every cycle of the 2026-10-09 capture, including while the boost was running, so this gateway simply has no boost target temperature. Handled like `ch-status` since ADR-014; no capture needed unless another gateway is expected to have it. **App evidence (2026-10-10):** the endpoint is real and the app knows the resource may be absent - `PointtService.getCurrentBoostTemperature()` reads a `FloatValue` (and `setBoostTemperature` writes a `PutFloatModel`), and `SharedProviderMapper.mapCentralHeatingBoostModel` hides the field via `shouldShowTemperature = min < max && boostTemperature.getValue() != null`. A pump without a boost target temperature therefore shows no temperature field in the vendor app either; `UNDEF` is the expected state.
- **`dhwCircuits/{id}/chargeRemainingTime`** - **resolved**: the vendor app reads this resource while an instant charge runs (`PointtService.getExtraDhwRemainingTime`, `FloatValue`), and the binding now exposes it as `dhw-circuit-<id>#charge-remaining-time`. See Resolved #9.
- **`recordings/*`** (e.g. `GET resource/recordings/heatSources/actualCHPower`) - unconfirmed whether this returns a single scalar or a `YRecording`-style time series (per `myapp-api-analysis.md`). Currently `EnergyMonitoringHandler` treats all `recordings/*` channels as scalars. Source: `EnergyMonitoringHandler.java` class Javadoc, `thing-types.xml` channel-type `energy-actual-ch-power` (and siblings).

### Resources answered with HTTP 403 (closed as a polling question)

- **HTTP 403 is now a definitive answer, not a retried failure** - the 2026-10-10 capture shows `/heatSources/hs1/chStatus` and `/heatSources/hs1/compressor/status` answering 403 in the probe while `/recordings/heatSources/emon/total/compressor` and `.../eheater` answer 403 during discovery. A permission gap cannot be cleared by retrying, so a resource that answers 403 in three consecutive cycles is dropped from the poll loop exactly like a 404 one (channel stays `UNDEF`, one `INFO` line, no further requests). See [ADR-015](ADR/015-http-403-as-definitive-resource-answer.md). This replaces the earlier behaviour where such a resource was fetched and logged once per cycle for the lifetime of the Thing.
- **Not open, recorded for completeness:** why the gateway answers 403 for `/heatSources/hs1/chStatus` while `/heatSources/hs1/type` and `/heatSources/hs1/numberOfStarts` answer 200 (a permission gap on that leaf, or its "not here" answer for a sub-id form it does serve) is a gateway-side detail the binding cannot influence. Both readings lead to the same binding behaviour: the channel stays `UNDEF` and the resource is no longer polled.

### Energy monitoring system-type detection and heat-pump resource paths (ADR-010)

- **`compressor-ch-power`/`compressor-dhw-power`/`compressor-total-power`** (e.g. `GET
  resource/recordings/heatSources/emon/ch/compressor`) and **`eheater-ch-power`/
  `eheater-dhw-power`/`eheater-total-power`** (analogous `emon/*/eheater` paths) - same
  scalar-vs-time-series uncertainty as the boiler `recordings/*` item above, not yet captured
  against a live gateway. Source: `EnergyMonitoringCompressorHandler.java`/
  `EnergyMonitoringEHeaterHandler.java` class Javadoc, `thing-types.xml` channel-types
  `energy-compressor-*`/`energy-eheater-*`.
- **`/system/type` and `/heatSources/hs1/type` literal values** - the strings
  `SystemTypeDetector` matches (`"boiler"`, `"heatpump_single"`, `"heatpump_cascade"`,
  `"Heatpump"`, `"OilBoiler"`, `"GasBoiler"`, `"unknownBoiler"`) were taken from decompiling the
  MyBuderus app's Kotlin source, not confirmed against any live gateway response. If a real K30/
  K40 gateway returns something these switch statements don't recognize, system-type detection
  silently falls through to `UNKNOWN` (fail-closed, ADR-010) instead of gating correctly - worth
  checking a live `TRACE` capture of both resources against an actual boiler and an actual
  heat-pump gateway. Source: `SystemTypeDetector.java`, ADR-010.
- **Whether the existing `energy-monitoring` (boiler) paths work on a K30/K40 boiler at all** -
  `actualCHPower`/`actualDHWPower`/`total/energyMonitoring/consumedEnergy` were only ever
  confirmed against an EMS2/Icom-family gateway (see the item above), not a K30/K40 (ConnectKey)
  one. ADR-010 narrows _when_ these paths are polled (boiler systems only) but does not itself
  verify they are reachable/correct for a K30/K40 boiler - no boiler gateway trace has been
  captured in this project yet. Source: `docs/changes/energy-monitoring-system-type-gating/
  proposal.md` Open Questions, ADR-010 Consequences.

### System-level modes

- **`season-optimizer-mode`** (`GET resource/system/seasonOptimizer/mode`) - exact enumeration of allowed values unconfirmed. Source: `thing-types.xml` channel-type `season-optimizer-mode`.
- **`notifications-active`** (`GET resource/notifications`) - response shape unconfirmed; currently exposed as a raw JSON string. Needs a capture while at least one notification/fault is active, since an empty-state response won't reveal the real shape. Source: `thing-types.xml` channel-type `notifications-active`.

### Zone thermostat heat/cool mode

- **Cool-mode variant of `zones/zone{n}/{heatCoolMode}/manualRoomSetpoint`** - only the `"heat"` segment has been exercised; `ZoneThermostatHandler` hardcodes it (`ZONE_MANUAL_ROOM_SETPOINT_TEMPLATE = "/zones/zone%s/heat/manualRoomSetpoint"`). A gateway actively running a heat pump in cooling mode would be needed to confirm the `"cool"` path segment and whether it needs a separate channel or a mode-switched one. Source: `ZoneThermostatHandler.java` class Javadoc, `BoschThermotechnologyBindingConstants.ResourcePaths`, `thing-types.xml` channel-type `zone-manual-room-setpoint`.

### Cascade heat sources

- **Multiple heat sources per gateway (`hs1`/`hs2`-style sub-ids)** - the tested gateway exposes exactly one heat source with no sub-id, so `HEAT_SOURCE_ID_DEFAULT = "1"` is hardcoded as the single instance id. A cascade system would be needed to confirm the actual sub-id shape and generalize this the same way heating/DHW circuits already are (ADR-006). Source: `BoschThermotechnologyBindingConstants.java` class Javadoc.

### Photovoltaic (only if PV/solar hardware is present)

- **`pv-inverter-info`** (`GET resource/pv/commissioning/inverterInfo`) - response shape unconfirmed; currently exposed as a raw JSON string. Source: `thing-types.xml` channel-type `pv-inverter-info`.

### Ventilation (only if a ventilation/HRV unit is present)

- **`ventilation-operation-mode`** (`GET resource/ventilation/zone1/operationMode`) - exact enumeration of allowed values unconfirmed. Partial clue: `myapp-api-analysis.md` lists a distinct endpoint `ventilation/operationModes/manual/fanSetpoint`, which suggests `"manual"` is one valid mode value - not a confirmed full enum, just a hint worth checking against a live gateway. Source: `thing-types.xml` channel-type `ventilation-operation-mode`.

### Air conditioning / RAC (only if an AC unit is present)

- **`ac-operation-mode`** (`GET resource/airConditioning/operationMode`) - exact enumeration of allowed values unconfirmed. Source: `thing-types.xml` channel-type `ac-operation-mode`.
- **`ac-fan-speed`** (`GET resource/airConditioning/fanSpeed`) - exact enumeration of allowed values unconfirmed. Source: `thing-types.xml` channel-type `ac-fan-speed`.

### Water softener (only if a water softener is present)

- **Resource path entirely unknown - and the previously-cited source doesn't actually confirm anything.** ADR-005/ADR-006 attribute a `deviceType` string `watersoftener` (`PointtConstants.POINT_DEVICE_TYPE_WATER_SOFTENER`) to `myapp-api-analysis.md`, but re-reading that file in full on 2026-07-31 turned up no `SystemType`, `WaterSoftener`, or `PointtConstants` reference anywhere in it - see the correction notes on both ADRs. This is the least-evidenced item in this document: not even the device-type string is confirmed, let alone a resource-tree prefix. Unlike every other item here, this cannot be narrowed down to "capture this one `GET`" - it needs either a fresh decompile/analysis of the app, or a live gateway that actually has a water softener attached, to even know where to look. Until then, `ChildThingDiscoveryService` does not probe for `water-softener` at all (see ADR-006), so it is never proposed for discovery. Source: `ChildThingDiscoveryService.java` class Javadoc, ADR-005, ADR-006.
