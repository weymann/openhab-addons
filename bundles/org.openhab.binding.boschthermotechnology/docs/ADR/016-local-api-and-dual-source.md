# ADR-016: Dual Source - PointT Cloud API and the Gateway's Local API

## Status

> Accepted

## Context

The K 40 RF / MX400 gateway is not only reachable through the PointT cloud API this binding has used
so far. Bosch publishes a second, documented interface for exactly this hardware: the _K 40 RF Local
API_, served by the gateway itself on the local network, with an OpenAPI specification of 261
operations and a Markdown guide
([bosch-home-comfort/api-docs](https://github.com/bosch-home-comfort/api-docs), OpenAPI under
Apache-2.0, documentation under CC-BY-4.0, © Bosch Thermotechnik GmbH).

That changes the picture in four ways.

First, **the hardware identity question is settled.** The vendor documentation lists one API for four
brand names: Bosch Connect-Key K 40 RF, **Buderus MX400**, and K 40 RF for IVT, Vulcano and
Worcester. "K40 or MX400" is therefore not a choice - it is the same platform, and the captured
cloud `deviceType: "k40"` with `versionHardware: "K40RF_v1"` matches it. A comparison against the
specification is a comparison against the same device.

Second, **the Local API answers a question the cloud leaves open.** ADR-014 closed the search for a
central-heating status with "no such resource exists", because the cloud answers 404 for
`/heatSources/chStatus`, the `hs1` sub-id form answers 403, and the vendor app only ever asks for
`chStatus`. The specification documents `/heatSources/flameStatus` ("Indicates whether the burner is
currently operating") - the Local API does have the signal.

Third, **it removes a cost.** A 2026-10-10 capture shows the binding generating roughly 110 resource
reads per minute (gateway poll every 60 s, heat pump every 10 s, no rate limiting or backoff
anywhere). Local reads do not touch the cloud and keep working while the cloud is unreachable.

Fourth, **it is not free.** The Local API needs gateway firmware 15.00.01 or newer (the captured
gateway runs 14.00.03), it authenticates differently, it needs a physical button press once, its TLS
certificate cannot be verified by hostname, and it is read-only today.

The question this ADR answers is how to get (2) and (3) without duplicating the binding. The answer
follows from what the binding already is: all nine handlers, the poll loop and every channel binding
are driven by **resource paths**, not by URLs. `ResourcePollingSupport` (ADR-006/ADR-014/ADR-015),
`StateMappers`, `CommandWriters` and the `ChannelResourceBinding` declarations are transport-agnostic
already. `ResourceDto` models the envelope both APIs send. The only cloud-specific pieces are URL
shaping, authentication, discovery and TLS.

## Decision

1. **The resource access seam is extracted, not duplicated.** `ResourceApi` declares exactly the
   operations the binding already called on `PointTApiClient`; `PointTApiClient` implements it
   unchanged (ADR-016 step 1 is a pure refactoring with no behaviour change, verified by the existing
   188 tests). `LocalApiClient` is the second implementation. No handler, no state mapper and no
   channel declaration changes because of the source.

1. **The path differences live in one value object.** `PathSemantics` maps a canonical resource path
   (the binding's own constants, which are the cloud API's paths) onto what a backend expects:
   the URL prefix, the gateway-scope requirement, and the three leaf renames observed between the two
   APIs - `/heatSources/hs1/type` is `/heatSources/{id}/heatPumpType` locally, the zone segment is
   `heating` locally and `heat` in the cloud, and the recording aggregate `emon/total/*` becomes
   `emon/hs1/*` locally (the Local API excludes `hs1` from its own heat-source id parameter).

1. **The source is pinned per Thing, never per request.** A new `apiSource` parameter on the
   `gateway` Thing accepts `CLOUD` (default), `LOCAL` and `AUTO`; `SourceAwareAccessProvider` resolves
   it once at initialization and never switches afterwards. `AUTO` prefers the Local API when it is
   paired and falls back to the cloud otherwise. The reason is that the two backends do not describe
   the same resource byte-identically - the cloud reports `unitOfMeasure: "hours"` for
   `boostDuration` where the specification documents `mins` for the same interval - so a per-request
   fallback could make one `Number:Time` channel jump between two representations of one quantity.

1. **Writes stay on the cloud.** The Local API is read-only ("For now, the API provides read-only
   access"). `SourceAwareAccessProvider.getWriteApiClient()` therefore always returns the cloud
   client, and `LocalApiClient.putResource` fails loudly rather than silently dropping a command.

1. **TLS trusts the gateway's certificate.** The gateway presents a certificate carrying a device
   identifier instead of its hostname or IP address, so hostname verification cannot succeed even
   with a trusted certificate; the vendor guide instructs clients to skip verification. The binding
   therefore uses a dedicated `HttpClient` with `new SslContextFactory.Client(true)` for gateway
   traffic, following the pattern already established in the openHAB DIRIGERA binding. The cloud
   keeps using the verifying shared client. The connection remains encrypted; the risk is a
   man-in-the-middle inside the local network, and certificate pinning is the planned mitigation.
   `HttpClientFactory.createHttpClient` returns a client that is not started, so the handler factory
   starts and stops it. A failed start is logged and does not prevent activation, because the cloud
   source works without this client.

1. **Pairing follows the gateway's own flow and the framework's rules.** Credentials come from the
   gateway label (`Login`, and `Pass` with all hyphens removed) as Thing configuration. The binding
   then asks for a token, which the gateway only accepts within five minutes of the WLAN and Wireless
   buttons being pressed simultaneously - it answers HTTP 412 `physical_proximity_unproven` until
   then, which is the state the polling loop waits on. The loop runs on the openHAB scheduler with
   `scheduleWithFixedDelay`, never as a blocking wait inside `initialize()`: overridden handler
   methods must return fast and bindings must not create threads. The resulting token does not
   expire and is stored through `StorageService`.

1. **mDNS discovery is added, and costs no dependency.** The gateway advertises
   `_hvac-open-api._tcp.local.`; `GatewayMdnsDiscoveryParticipant` proposes a `gateway` Thing with the
   resolved address and preselects `apiSource = LOCAL`. `javax.jmdns` is provided by openHAB core as
   an OSGi package, so no `pom.xml` change and no dependency review is involved.

## Alternatives considered

- **A second, parallel binding for the Local API.** Rejected: it would duplicate the resource model,
  the nine handlers, the channel declarations and the poll loop, and it would split one device across
  two bindings, which is exactly what ADR-005/ADR-006 avoided for the child things.
- **`if (local) ... else ...` in every handler.** Rejected: the same seam is needed either way, and
  scattered branching would have to be repeated in the poll loop, both discovery services and every
  diagnosis path.
- **Per-request fallback from local to cloud** (mirroring the ADR-014 "unsupported resource" logic).
  Rejected for the unit-shape reason in decision 3. Kept as an option if the two APIs are ever shown
  to agree field by field.
- **Map HTTP 403 and 404 of the Local API onto `Optional.empty()` inside `LocalApiClient`** so that
  absent resources fall back silently. Rejected: the caller must know that the local source could not
  answer, because falling back is a policy of `SourceAwareAccessProvider`, not of the transport.
- **Certificate pinning from the start.** Not rejected but deferred: the specification's examples use
  `--insecure`, and the fingerprint is only obtainable once someone has a firmware 15.00.01 device at
  hand. Documented as the next step rather than guessed at.
- **Using the shared `getCommonHttpClient()` for gateway traffic.** Impossible: the shared client
  verifies certificates, and the gateway's certificate cannot pass hostname verification.

## Consequences

### Positive

- The Local API's resources are reachable without touching a single handler or channel declaration.
  Everything ADR-006/ADR-014/ADR-015 built stays valid - including the 404/403 handling, which now
  applies against whichever source the Thing uses.
- A local source removes roughly 110 cloud reads per minute per gateway and keeps working during a
  cloud outage.
- `/heatSources/flameStatus`, the local leaf names and the dynamic `/signals` tree become reachable,
  which is what the outstanding `ch-status` question needed.
- The feature is opt-in: `apiSource` defaults to `CLOUD`, so existing installations behave exactly as
  before.

### Negative

- **The feature cannot be verified against the captured gateway.** It runs firmware 14.00.03; the
  Local API requires 15.00.01 or newer. Everything in this change is therefore written against the
  vendor specification and only its non-local paths are covered by the existing tests. This must be
  stated in the README rather than glossed over.
- TLS verification is disabled for gateway traffic. Anybody on the same network can impersonate the
  gateway. Certificate pinning is the planned mitigation; until then the feature is opt-in.
- A gateway reachable both ways appears twice in the Inbox: the cloud discovery knows the gateway id
  but not the LAN address, mDNS knows the address but not the id, and neither identifier can be
  derived from the other before authentication.
- The Local API is read-only, so the source choice silently does not apply to commands. A user who
  selects `LOCAL` expecting "everything local" will still see writes go to the cloud.
- Two clients with different TLS configurations now exist in the factory, so `pom.xml` and the OSGi
  bundle gain a second Jetty client to start and stop.

## Evidence Notes

- Path and shape evidence for the mappings in decision 2 comes from the vendor specification
  (`openapi/k-40-rf.yaml`, v15.00.01): `HeatSourceIdParameter` enumerates `hs1`-`hs6`,
  `RecordingHeatSourceIdParameter` deliberately starts at `hs2`, `/zones/{zoneId}/heating/...` and
  `/zones/{zoneId}/cooling/...` are documented, and `/heatSources/chStatus` does not exist.
- The opposite direction is not evidence: 30 of the 53 resource paths this binding uses are absent
  from the specification yet answer 200 in the cloud today (`awayMode`, `silentMode`,
  `seasonOptimizer`, `holidayMode`, `gateway/serialId`, the boost and charge writes, `pv/*`,
  `pool/enabled`, `zones/list`). The specification is the local API's, not the cloud's, so absence
  there proves nothing about the cloud. A path present in the specification does exist; a path
  missing from it may still exist in the cloud.

---

_Related: [ADR-002](002-oauth-pkce-authorization-flow.md) (cloud authentication),
[ADR-006](006-child-thing-discovery-and-handler-design.md) (poll loop and discovery),
[ADR-009](009-http-401-vs-403-classification.md),
[ADR-014](014-resource-envelope-absence-and-units.md),
[ADR-015](015-http-403-as-definitive-resource-answer.md)._
