# Tasks: Resource Envelope (`values`), Missing Resources and Gateway-Declared Units

## 1. Resource envelope

- [x] 1.1 `ResourceDto`: add `values` and `unitOfMeasure`.
- [x] 1.2 `ResourcePollingSupport.poll()`: resolve the payload as `value` -> `references` -> `values`.
- [x] 1.3 `StateMappers.hasEntries`/`entryCount`: read all three list shapes, ignore blank entries.

## 2. Absent resources

- [x] 2.1 `ChannelResourceBinding.asOptional()` for resources that legitimately disappear.
- [x] 2.2 `poll()`: fetch via `tryGetResource()`, publish `UNDEF` for an answered 404, count it as
      "gateway responded" for the Thing status.
- [x] 2.3 Mark a non-optional resource unsupported after consecutive 404s, stop polling it, log once
      at `INFO`; reset the counter on any successful fetch.
- [x] 2.4 `handleCommand`: ignore commands for a channel whose resource is known to be unsupported.
- [x] 2.5 `HeatpumpHandler`: mark `boost-remaining-time` optional.

## 3. Units

- [x] 3.1 `ResourceValue`: carry the declared `unitOfMeasure`.
- [x] 3.2 `StateMappers.durationAs(Unit)`: convert `s`/`mins`/`hours` into the channel's unit,
      `UNDEF` for an unknown or missing unit.
- [x] 3.3 `CommandWriters.numberIn(Unit)`: convert a `QuantityType` command into the resource's unit.
- [x] 3.4 `HeatpumpHandler`: boost duration/remaining time, DHW charge duration and total working
      time use the unit-aware mappers.
- [x] 3.5 `thing-types.xml`: `Number:Time` for the three time channels, `dhw-charge-duration` minimum
      aligned with the gateway's `minValue: 60`.

## 4. Silent mode

- [x] 4.1 `GatewayHandler`: `silent-mode-enabled` reads `auto` as ON (`StateMappers.activeUnlessOff`).

## 5. Tests

- [x] 5.1 `StateMappersTest`: `values` shapes, blank entries, `durationAs` conversion table.
- [x] 5.2 `CommandWritersTest`: `numberIn`.
- [x] 5.3 `ResourcePollingSupportTest`: `values` envelope, optional 404, unsupported threshold,
      ignored command.
- [x] 5.4 `HeatpumpHandlerTest`, `GatewayHandlerTest`: `tryGetResource` stubs, silent-mode mapping
      (`AbstractSimpleChildHandlerTest` and `ZoneThermostatHandlerTest` moved to the same stubs).

## 6. Documentation and verification

- [x] 6.1 `docs/OPEN-QUESTIONS.md`: three items resolved, three new ones added.
- [x] 6.2 `README.md`: channel table (item types, silent mode, working time). Also fixed the four
      pre-existing `MD029` ordered-list findings in the README, which failed the binding's
      `markdownlint` build step.
- [x] 6.3 `mvn i18n:generate-default-translations` (also closes the open task 3b.4 of
      `docs/changes/write-tokens-and-diagnostics/`). The regenerated file brings the default
      translations back in sync with `thing-types.xml`, which they had drifted away from.
- [x] 6.4 `mvn spotless:apply` and `mvn install` both green: 170 tests, `markdownlint`, `checkstyle`
      and `pmd` clean, no compiler warnings in `default-compile`. Two environment caveats, neither
      caused by this change:
      - `mvn clean` cannot run on this machine: `target/code-analysis/suppressions.xml` is locked by
        the file sandbox (readable, but not writable, renamable or deletable, with no deny ACE), so
        the SAT `spotbugs` goal fails while writing that file. `install` without `clean` and with
        `-Dspotbugs.skip=true` is the workaround; `checkstyle` and `pmd` do run.
      - `ChildThingDiscoveryServiceTest` failed once in a full run (line 159, compressor not
        proposed) and passed 3/3 in isolation and in every other full run. It is a pre-existing,
        order/load-sensitive flake unrelated to this change - its asserts read a plain `ArrayList`
        filled by the discovery listener - and should get a bounded wait plus a thread-safe
        collection in its own change.

## 7. Follow-up from the decompiled vendor app (2026-10-10)

The three questions task 6.1 left open were answered from the decompiled MyBuderus app 4.0.0
(`C:\Projects\APKs\MyBuderusApp`) - see the "Follow-up" section of ADR-014 for the evidence.

- [x] 7.1 `ch-status`: the app requests exactly `heatSources/chStatus` (`StringValue`, values
      `"on"`/`"off"`) and tolerates its 404 - the path is confirmed, so only ADR-014's absence handling
      applies and the channel stays `UNDEF` on a gateway without the resource.
- [x] 7.2 `dhw-circuit-<id>#charge-remaining-time` added for
      `dhwCircuits/{id}/chargeRemainingTime` (`Number:Time`, read-only, optional).
- [x] 7.3 `silent-mode-enabled` writes `"on"`/`"off"` string tokens instead of a JSON boolean.
- [x] 7.4 Same correction for `pool#enabled` and `photovoltaic#enabled`, which the app also writes
      with a `PutStringModel` (`"on"`/`"off"`).
- [x] 7.5 Tests: `HeatpumpHandlerTest` (the new channel exists), `GatewayHandlerTest` (the silent-mode
      write is a String token).
- [ ] 7.6 Open: the zone thermostat child lock keeps the JSON-boolean writer - `PointtService` has no
      `childLock` endpoint, so the app offers no evidence for it (`docs/OPEN-QUESTIONS.md`).
- [x] 7.7 `heat-source-<n>#compressor-status` added for `/heatSources/compressor/status` (`Number`
      with 8 options, read-only) - the live state the app shows on its "My Heat Pump" overview and the
      meaningful heat-pump counterpart of the boiler-oriented `ch-status`.
- [x] 7.8 `boost-temperature` documented as an absent-by-design resource: the app has the endpoint
      (`FloatValue` read, `PutFloatModel` write) and hides the field when no value arrives
      (`shouldShowTemperature`), so `UNDEF` on the K40 is expected, not a defect.
