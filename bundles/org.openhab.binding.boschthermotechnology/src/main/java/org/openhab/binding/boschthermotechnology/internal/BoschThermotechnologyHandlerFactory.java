/*
 * Copyright (c) 2010-2026 Contributors to the openHAB project
 *
 * See the NOTICE file(s) distributed with this work for additional
 * information.
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Public License 2.0 which is available at
 * http://www.eclipse.org/legal/epl-2.0
 *
 * SPDX-License-Identifier: EPL-2.0
 */
package org.openhab.binding.boschthermotechnology.internal;

import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.*;

import java.util.Hashtable;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.WWWAuthenticationProtocolHandler;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.SingleKeyIdAuthClient;
import org.openhab.binding.boschthermotechnology.internal.discovery.ChildThingDiscoveryService;
import org.openhab.binding.boschthermotechnology.internal.discovery.GatewayDiscoveryService;
import org.openhab.binding.boschthermotechnology.internal.handler.AcUnitHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.AccountBridgeHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.EnergyMonitoringCompressorHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.EnergyMonitoringEHeaterHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.EnergyMonitoringHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.GatewayHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.HeatpumpHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.PoolHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.PvHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.VentilationZoneHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.WaterSoftenerHandler;
import org.openhab.binding.boschthermotechnology.internal.handler.ZoneThermostatHandler;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.Storage;
import org.openhab.core.storage.StorageService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.BaseThingHandlerFactory;
import org.openhab.core.thing.binding.ThingHandler;
import org.openhab.core.thing.binding.ThingHandlerFactory;
import org.osgi.framework.ServiceRegistration;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;

/**
 * The {@link BoschThermotechnologyHandlerFactory} creates every handler this binding defines and
 * registers/unregisters their discovery services: {@link AccountBridgeHandler} plus a
 * {@link GatewayDiscoveryService} per account bridge (unchanged, ADR-004), and - since
 * ADR-005/ADR-006 - {@link GatewayHandler} plus a {@link ChildThingDiscoveryService} per gateway
 * bridge, and the ten plain child handlers ({@link HeatpumpHandler}, {@link PvHandler},
 * {@link PoolHandler}, {@link VentilationZoneHandler}, {@link ZoneThermostatHandler},
 * {@link EnergyMonitoringHandler}, {@link EnergyMonitoringCompressorHandler},
 * {@link EnergyMonitoringEHeaterHandler}, {@link AcUnitHandler}, {@link WaterSoftenerHandler}) -
 * the last two energy-monitoring handlers added by ADR-010, proposed only for heat-pump systems.
 *
 * <p>
 * Uses constructor-based {@code @Reference}/{@code @Activate} injection. Confirmed to work against
 * this bundle's actual inherited parent {@code pom.xml}: the generated
 * {@code OSGI-INF/....BoschThermotechnologyHandlerFactory.xml} component descriptor correctly
 * declares {@code init="2"} with both constructor parameters wired as SCR v1.4.0
 * {@code <reference parameter="...">} elements, so no field-based {@code @Reference} + setter
 * fallback is needed.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@Component(configurationPid = "binding.boschthermotechnology", service = ThingHandlerFactory.class)
public class BoschThermotechnologyHandlerFactory extends BaseThingHandlerFactory {

    private static final Set<ThingTypeUID> SUPPORTED_THING_TYPES_UIDS = Set.of(THING_TYPE_ACCOUNT, THING_TYPE_GATEWAY,
            THING_TYPE_HEATPUMP, THING_TYPE_PV, THING_TYPE_POOL, THING_TYPE_VENTILATION_ZONE,
            THING_TYPE_ZONE_THERMOSTAT, THING_TYPE_ENERGY_MONITORING, THING_TYPE_ENERGY_MONITORING_COMPRESSOR,
            THING_TYPE_ENERGY_MONITORING_EHEATER, THING_TYPE_AC_UNIT, THING_TYPE_WATER_SOFTENER);

    /** Consumer name of the Local API client - openHAB core accepts 4 to 20 characters. */
    private static final String LOCAL_API_CONSUMER_NAME = "bosch-thermo-local";

    private final HttpClientFactory httpClientFactory;
    private final StorageService storageService;

    private final Logger logger = LoggerFactory.getLogger(BoschThermotechnologyHandlerFactory.class);

    /**
     * Client for the gateway's Local API, which cannot be used with the shared client: the gateway
     * presents a certificate carrying a device identifier instead of its hostname or IP address, so
     * hostname verification cannot succeed even with a trusted certificate. The vendor documentation
     * therefore instructs clients to skip certificate verification, and this client trusts every
     * certificate for that one purpose - it is used for gateway traffic only, the cloud keeps using
     * the verifying shared client. The connection stays encrypted; see ADR-016 for the trade-off and
     * for the planned certificate pinning.
     */
    private final HttpClient localApiHttpClient;

    /**
     * Shared by both discovery-service kinds ({@code GatewayDiscoveryService} per account bridge,
     * {@code ChildThingDiscoveryService} per gateway bridge) - safe because a {@link ThingUID}
     * already encodes the thing type, so account and gateway bridge UIDs never collide as keys.
     */
    private final Map<ThingUID, ServiceRegistration<?>> discoveryServiceRegistrations = new ConcurrentHashMap<>();

    @Activate
    public BoschThermotechnologyHandlerFactory(@Reference HttpClientFactory httpClientFactory,
            @Reference StorageService storageService) {
        this.httpClientFactory = httpClientFactory;
        this.storageService = storageService;

        SslContextFactory.Client acceptAllCertificates = new SslContextFactory.Client(true);
        this.localApiHttpClient = httpClientFactory.createHttpClient(LOCAL_API_CONSUMER_NAME, acceptAllCertificates);
        try {
            localApiHttpClient.start();
            // Same workaround as the DIRIGERA binding: Jetty's authentication protocol handler would react
            // to a 401 by attempting an authentication exchange instead of surfacing the status, which this
            // binding needs to classify itself (ADR-009). Jetty registers the handler during start(), so
            // removing it earlier has no effect.
            localApiHttpClient.getProtocolHandlers().remove(WWWAuthenticationProtocolHandler.NAME);
        } catch (Exception e) {
            // Catching is unavoidable because of HttpClient.start()'s signature; the cloud source must
            // stay usable without the Local API client.
            logger.warn("Could not start the Local API HTTP client: {}", e.getMessage());
        }
    }

    @Deactivate
    public void deactivate() {
        try {
            localApiHttpClient.stop();
        } catch (Exception e) {
            // Catching is unavoidable because of HttpClient.stop()'s signature; a failure to stop the
            // client during shutdown must not prevent the bundle from deactivating.
            logger.warn("Could not stop the Local API HTTP client: {}", e.getMessage());
        }
    }

    @Override
    public boolean supportsThingType(ThingTypeUID thingTypeUID) {
        return SUPPORTED_THING_TYPES_UIDS.contains(thingTypeUID);
    }

    @Override
    protected @Nullable ThingHandler createHandler(Thing thing) {
        ThingTypeUID thingTypeUID = thing.getThingTypeUID();

        if (THING_TYPE_ACCOUNT.equals(thingTypeUID) && thing instanceof Bridge bridge) {
            Gson gson = new Gson();
            HttpClient httpClient = httpClientFactory.getCommonHttpClient();
            SingleKeyIdAuthClient authClient = new SingleKeyIdAuthClient(httpClient, gson);
            PointTApiClient apiClient = new PointTApiClient(httpClient, gson);
            // One Storage per bridge instance, keyed by its own UID - keeps tokens of different
            // accounts separate without needing to prefix keys manually.
            Storage<String> tokenStorage = storageService.getStorage(bridge.getUID().getAsString());
            AccountBridgeHandler bridgeHandler = new AccountBridgeHandler(bridge, authClient, apiClient, tokenStorage);
            GatewayDiscoveryService discoveryService = registerGatewayDiscoveryService(bridgeHandler);
            // In addition to the user manually triggering a scan from the Inbox, also scan once
            // automatically every time the bridge reaches ONLINE (fresh login or a restored
            // session), so newly registered gateways show up without a manual step.
            bridgeHandler.setDiscoveryScanTrigger(() -> discoveryService.startScan(null));
            return bridgeHandler;
        }

        if (THING_TYPE_GATEWAY.equals(thingTypeUID) && thing instanceof Bridge bridge) {
            // One Storage per gateway instance, keyed by its own UID, so the Local API tokens of
            // several gateways on the same account stay separate (ADR-016).
            Storage<String> localTokenStorage = storageService.getStorage(bridge.getUID().getAsString());
            GatewayHandler gatewayHandler = new GatewayHandler(bridge, localApiHttpClient, localTokenStorage);
            ChildThingDiscoveryService discoveryService = registerChildThingDiscoveryService(gatewayHandler);
            // Mirrors the account bridge's own automatic scan-on-online behavior (ADR-004) one
            // level down - see GatewayHandler.updateStatus(...).
            gatewayHandler.setChildDiscoveryScanTrigger(() -> discoveryService.startScan(null));
            return gatewayHandler;
        }

        if (THING_TYPE_HEATPUMP.equals(thingTypeUID)) {
            return new HeatpumpHandler(thing);
        }
        if (THING_TYPE_PV.equals(thingTypeUID)) {
            return new PvHandler(thing);
        }
        if (THING_TYPE_POOL.equals(thingTypeUID)) {
            return new PoolHandler(thing);
        }
        if (THING_TYPE_VENTILATION_ZONE.equals(thingTypeUID)) {
            return new VentilationZoneHandler(thing);
        }
        if (THING_TYPE_ZONE_THERMOSTAT.equals(thingTypeUID)) {
            return new ZoneThermostatHandler(thing);
        }
        if (THING_TYPE_ENERGY_MONITORING.equals(thingTypeUID)) {
            return new EnergyMonitoringHandler(thing);
        }
        if (THING_TYPE_ENERGY_MONITORING_COMPRESSOR.equals(thingTypeUID)) {
            return new EnergyMonitoringCompressorHandler(thing);
        }
        if (THING_TYPE_ENERGY_MONITORING_EHEATER.equals(thingTypeUID)) {
            return new EnergyMonitoringEHeaterHandler(thing);
        }
        if (THING_TYPE_AC_UNIT.equals(thingTypeUID)) {
            return new AcUnitHandler(thing);
        }
        if (THING_TYPE_WATER_SOFTENER.equals(thingTypeUID)) {
            return new WaterSoftenerHandler(thing);
        }

        return null;
    }

    @Override
    protected void removeHandler(ThingHandler thingHandler) {
        if (thingHandler instanceof AccountBridgeHandler || thingHandler instanceof GatewayHandler) {
            ServiceRegistration<?> registration = discoveryServiceRegistrations
                    .remove(thingHandler.getThing().getUID());
            if (registration != null) {
                registration.unregister();
            }
        }
        super.removeHandler(thingHandler);
    }

    private GatewayDiscoveryService registerGatewayDiscoveryService(AccountBridgeHandler bridgeHandler) {
        GatewayDiscoveryService discoveryService = new GatewayDiscoveryService(bridgeHandler);
        ServiceRegistration<?> registration = bundleContext.registerService(DiscoveryService.class.getName(),
                discoveryService, new Hashtable<>());
        discoveryServiceRegistrations.put(bridgeHandler.getThing().getUID(), registration);
        return discoveryService;
    }

    private ChildThingDiscoveryService registerChildThingDiscoveryService(GatewayHandler gatewayHandler) {
        ChildThingDiscoveryService discoveryService = new ChildThingDiscoveryService(gatewayHandler);
        ServiceRegistration<?> registration = bundleContext.registerService(DiscoveryService.class.getName(),
                discoveryService, new Hashtable<>());
        discoveryServiceRegistrations.put(gatewayHandler.getThing().getUID(), registration);
        return discoveryService;
    }
}
