# ADR-013: Enumeration Channels Are Number (with Options) or Switch - No String Channels Where the Value Set Is Known

## Status

> Accepted

## Context

Several channels passed the raw PointT String through (`season-optimizer-mode`,
`ventilation-operation-mode`, `ac-operation-mode`, `ac-fan-speed`, `holiday-mode-active`,
`notifications-active`, `heat-source-ch-status`). Free-text String items are hard to use in rules,
sitemaps and UIs. ADR-003 already established Number + `<options>` for `dhw-operation-mode`.

## Decision

- **Enumerations** become `Number` channels with `<state><options>`. `OptionMapping` maps the
  wire strings to the list index (the code). Reading is case-insensitive; an unmapped value yields
  `UNDEF` and is logged at INFO once per value (DEBUG afterwards). Writing uses the last spelling
  observed on the gateway, otherwise the declared spelling. Out-of-range codes and non-numeric
  commands are rejected without a request.
- **`heat-source-ch-status`** becomes `Switch` (read-only): the vendor app only tests for `"off"`,
  so `off` -> OFF, any other string -> ON (`StateMappers.activeUnlessOff`).
- **`holiday-mode-active`** becomes `Switch` (read-only): ON if the `refEnum` list
  `holidayMode/activeModes` has entries (`StateMappers.hasEntries`).
- **`notifications-active`** becomes `Number` (read-only): number of entries of the `refEnum` list
  (`StateMappers.entryCount`). List resources carry `references` instead of `value`; `ResourceDto`
  models both and `ResourcePollingSupport` falls back to `references`.
- **`away-mode-enabled`** is written with the String tokens `on`/`off` (`onOffTokens`), as the app
  does (`PutStringModel`).
- **Remains String:** `pv-inverter-info` - structured data, no value set known.

## Evidence per channel

| Channel | Evidence |
|---|---|
| ventilation operation mode | 13 wire values confirmed in the vendor app |
| heat-source-ch-status | app tests only for `off` |
| away-mode token | app (`PutStringModel`), not verified on a pump |
| season optimizer mode | enum names from the app, wire spelling unverified |
| ac operation mode / fan speed | values from the vendor's other backend, **not confirmed for PointT** |
| holiday / notifications | list shape assumed from the `refEnum` envelope |

## Consequences

- Changing the item type of existing channels breaks existing item links; users must re-link or
  recreate items.
- New option labels need `mvn i18n:generate-default-translations`.
- Unexpected wire values show up as `UNDEF` plus an INFO line, so wrong assumptions are visible in
  the log rather than silently wrong.
