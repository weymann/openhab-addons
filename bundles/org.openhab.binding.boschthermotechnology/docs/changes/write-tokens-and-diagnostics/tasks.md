# Tasks: String-Token Writes, Read-Back, Diagnostics, Probe-Based Energy Discovery

## 1. Write path

- [x] 1.1 Add `CommandWriters.onOffTokens(String, String)`.
- [x] 1.2 Use it for `dhw-charge` (`start`/`stop`) and `dhw-reduce-temp-on-alarm` (`on`/`off`) in
      `HeatpumpHandler`.
- [x] 1.3 `ResourcePollingSupport.handleCommand`: no `OFFLINE` on a failed write, schedule read-back
      polls after 2 s and 10 s, log command/path/value.

## 2. Diagnostics

- [x] 2.1 `PointTApiClient.getResource`: `DEBUG` raw body when `value` is missing.
- [x] 2.2 `ResourcePollingSupport.poll`: cycle summary (`DEBUG`), per-channel trace (`TRACE`).
- [x] 2.3 `PointTApiClient.putResource`: log which payload variant was accepted.
- [x] 2.4 Discovery and `SystemTypeDetector`: log probe results and raw values.

## 3. Discovery

- [x] 3.1 Probe `ENERGY_COMPRESSOR_TOTAL_POWER`/`ENERGY_EHEATER_TOTAL_POWER` before proposing the
      respective thing; 404/403/other non-token failures mean "not proposed".

## 3b. String channels -> Number/Switch (ADR-013)

- [x] 3b.1 `OptionMapping`, `StateMappers.hasEntries/entryCount/activeUnlessOff`, `ResourceDto.references`.
- [x] 3b.2 Handlers, `thing-types.xml`, README switched; `pv-inverter-info` stays String.
- [x] 3b.3 Tests: `OptionMappingTest`, `StateMappersTest`, `ResourcePollingSupportTest`.
- [ ] 3b.4 `mvn i18n:generate-default-translations` for the new option labels.

## 4. Verification

- [x] 4.1 Unit tests: `CommandWritersTest`, `ResourcePollingSupportTest`,
      `ChildThingDiscoveryServiceTest`.
- [ ] 4.2 Run `mvn clean install` (not possible in the authoring environment - no Maven repository
      access) and live-verify extra hot water write, probe logs, and the `NULL` channels.
