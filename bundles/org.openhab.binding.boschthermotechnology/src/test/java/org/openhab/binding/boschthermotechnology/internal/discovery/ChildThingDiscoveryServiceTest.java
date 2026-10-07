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
package org.openhab.binding.boschthermotechnology.internal.discovery;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CONFIG_GATEWAY_ID;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.ENERGY_COMPRESSOR_TOTAL_POWER;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.ENERGY_EHEATER_TOTAL_POWER;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEATING_CIRCUITS_LIST;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.POOL_ENABLED;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.PV_LIST;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.SYSTEM_TYPE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_ENERGY_MONITORING;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_ENERGY_MONITORING_COMPRESSOR;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_ENERGY_MONITORING_EHEATER;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_GATEWAY;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_HEATPUMP;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_POOL;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_PV;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.openhab.binding.boschthermotechnology.internal.handler.GatewayHandler;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.config.discovery.DiscoveryListener;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryService;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

import com.google.gson.JsonPrimitive;

/**
 * Tests for {@link ChildThingDiscoveryService}'s system-type gating of the energy-monitoring
 * thing-types - see the scenarios in
 * {@code docs/changes/energy-monitoring-system-type-gating/specs/discovery/spec.md}. One test
 * also exercises {@code pv}/{@code pool} discovery in the same scan as the new system-type
 * gating, to guard against a regression in the surrounding, otherwise-unaffected discovery
 * signals ({@code ventilation-zone}, {@code zone-thermostat}, {@code ac-unit} are not
 * re-verified here - untouched by this change and already covered structurally by the other
 * `tryGetResource`/list-read branches this class shares).
 *
 * @author Bernd Weymann - Initial contribution
 */
class ChildThingDiscoveryServiceTest {

    private static final ThingUID GATEWAY_UID = new ThingUID(THING_TYPE_GATEWAY, "gw1");

    private final GatewayHandler gatewayHandler = mock(GatewayHandler.class);
    private final PointTApiClient apiClient = mock(PointTApiClient.class);
    private final List<ThingTypeUID> discoveredTypes = new ArrayList<>();
    private ChildThingDiscoveryService service = new ChildThingDiscoveryService(gatewayHandler);

    @BeforeEach
    void setUp() throws Exception {
        Bridge gatewayThing = BridgeBuilder.create(THING_TYPE_GATEWAY, GATEWAY_UID)
                .withConfiguration(new Configuration(Map.of(CONFIG_GATEWAY_ID, "gw1"))).build();
        when(gatewayHandler.getThing()).thenReturn(gatewayThing);
        when(gatewayHandler.getValidAccessToken()).thenReturn("token");
        when(gatewayHandler.getApiClient()).thenReturn(apiClient);

        // Default: no heating/DHW/PV circuits, no pool/ventilation/AC, no zones - overridden per
        // test as needed.
        when(apiClient.listResourceIds(any(), any(), any())).thenReturn(List.of());
        when(apiClient.tryGetResource(any(), any(), any())).thenReturn(Optional.empty());

        discoveredTypes.clear();
        service = new ChildThingDiscoveryService(gatewayHandler);
        service.addDiscoveryListener(new DiscoveryListener() {
            @Override
            public void thingDiscovered(DiscoveryService source, DiscoveryResult result) {
                discoveredTypes.add(result.getThingTypeUID());
            }

            @Override
            public void thingRemoved(DiscoveryService source, ThingUID thingUID) {
                // not used by these tests
            }

            @Override
            public Collection<ThingUID> removeOlderResults(DiscoveryService source, Instant timestamp,
                    Collection<ThingTypeUID> thingTypeUIDs, ThingUID bridgeUID) {
                return List.of();
            }
        });
    }

    private void givenHasHeatpump() throws Exception {
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of("hc1"));
    }

    private void givenSystemType(String value) throws Exception {
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive(value))));
    }

    private void givenResourcePresent(String path) throws Exception {
        when(apiClient.tryGetResource(any(), any(), eq(path)))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(0))));
    }

    @Test
    void whenBoilerSystemThenOnlyEnergyMonitoringProposed() throws Exception {
        // Arrange
        givenHasHeatpump();
        givenSystemType("boiler");

        // Act
        service.startScan();

        // Assert
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING), "discovered types were: " + discoveredTypes);
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_COMPRESSOR));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_EHEATER));
    }

    @Test
    void whenHeatPumpSystemWithBothRecordingsThenCompressorAndEHeaterProposedNotEnergyMonitoring() throws Exception {
        // Arrange
        givenHasHeatpump();
        givenSystemType("heatpump_single");
        givenResourcePresent(ENERGY_COMPRESSOR_TOTAL_POWER);
        givenResourcePresent(ENERGY_EHEATER_TOTAL_POWER);

        // Act
        service.startScan();

        // Assert
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING));
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_COMPRESSOR));
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_EHEATER));
    }

    @Test
    void whenHeatPumpHasNoEHeaterRecordingThenOnlyCompressorProposed() throws Exception {
        // Arrange - the e-heater probe answers HTTP 404 (default mock: Optional.empty())
        givenHasHeatpump();
        givenSystemType("heatpump_single");
        givenResourcePresent(ENERGY_COMPRESSOR_TOTAL_POWER);

        // Act
        service.startScan();

        // Assert
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_COMPRESSOR));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_EHEATER));
    }

    @Test
    void whenEHeaterProbeIsForbiddenThenItIsNotProposedAndScanContinues() throws Exception {
        // Arrange - HTTP 403 is a permission gap for that one resource (ADR-009), not a dead token
        givenHasHeatpump();
        givenSystemType("heatpump_single");
        givenResourcePresent(ENERGY_COMPRESSOR_TOTAL_POWER);
        when(apiClient.tryGetResource(any(), any(), eq(ENERGY_EHEATER_TOTAL_POWER)))
                .thenThrow(new PointTApiException("forbidden", 403));
        when(apiClient.listResourceIds(any(), any(), eq(PV_LIST))).thenReturn(List.of("pv1"));

        // Act
        service.startScan();

        // Assert
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_COMPRESSOR));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_EHEATER));
        assertTrue(discoveredTypes.contains(THING_TYPE_PV));
    }

    @Test
    void whenSystemTypeUnknownThenNoEnergyMonitoringThingProposedButHeatpumpStillIs() throws Exception {
        // Arrange
        givenHasHeatpump();
        // /system/type and /heatSources/hs1/type both default to Optional.empty() from setUp().

        // Act
        service.startScan();

        // Assert
        assertTrue(discoveredTypes.contains(THING_TYPE_HEATPUMP));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_COMPRESSOR));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_EHEATER));
    }

    @Test
    void whenPvAndPoolPresentAlongsideHeatPumpThenAllAreProposedCorrectlyInTheSameScan() throws Exception {
        // Arrange - a heat-pump gateway that also has PV and a pool; makes sure the system-type
        // gating added by this change did not regress the unrelated pv/pool discovery signals
        // that share the same startScan() method.
        givenHasHeatpump();
        givenSystemType("heatpump_single");
        givenResourcePresent(ENERGY_COMPRESSOR_TOTAL_POWER);
        givenResourcePresent(ENERGY_EHEATER_TOTAL_POWER);
        when(apiClient.listResourceIds(any(), any(), eq(PV_LIST))).thenReturn(List.of("pv1"));
        when(apiClient.tryGetResource(any(), any(), eq(POOL_ENABLED)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive(true))));

        // Act
        service.startScan();

        // Assert
        assertTrue(discoveredTypes.contains(THING_TYPE_PV));
        assertTrue(discoveredTypes.contains(THING_TYPE_POOL));
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_COMPRESSOR));
        assertTrue(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING_EHEATER));
        assertFalse(discoveredTypes.contains(THING_TYPE_ENERGY_MONITORING));
    }

    @Test
    void whenNoHeatpumpThenSystemTypeIsNeverProbed() throws Exception {
        // Arrange: hasHeatpump stays false (default mocks from setUp())

        // Act
        service.startScan();

        // Assert
        verify(apiClient, never()).tryGetResource(any(), any(), eq(SYSTEM_TYPE));
        assertTrue(discoveredTypes.isEmpty());
    }
}
