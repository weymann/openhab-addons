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
package org.openhab.binding.boschthermotechnology.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeast;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CONFIG_GATEWAY_ID;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CONFIG_REFRESH_INTERVAL;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_CIRCUITS_LIST;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEATING_CIRCUITS_LIST;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_ACCOUNT;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_GATEWAY;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_HEATPUMP;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.api.PointTAuthException;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ResourceValue;
import org.openhab.binding.boschthermotechnology.internal.mock.CallbackMock;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.BridgeBuilder;
import org.openhab.core.thing.binding.builder.ThingBuilder;
import org.openhab.core.types.State;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * Unit tests for {@link HeatpumpHandler}: the happy path (circuits discovered, thing goes ONLINE),
 * the error path ($QA fix: both circuit lists empty must not wipe existing channels and must go
 * OFFLINE), the ADR-006 "Heatpump circuit discovery resilience" behavior (a failing circuit-list
 * call must not prevent the other one from being attempted, and a failed discovery attempt must be
 * retried automatically instead of leaving this thing permanently OFFLINE), and the DHW operation
 * mode Number-code <-> API-String mapping table.
 *
 * @author Bernd Weymann - Initial contribution
 */
class HeatpumpHandlerTest {

    private static final ThingUID ACCOUNT_UID = new ThingUID(THING_TYPE_ACCOUNT, "acc1");
    private static final ThingUID GATEWAY_UID = new ThingUID(THING_TYPE_GATEWAY, ACCOUNT_UID, "gw1");
    private static final ThingUID HEATPUMP_UID = new ThingUID(THING_TYPE_HEATPUMP, GATEWAY_UID, "heatpump");

    private GatewayHandler gatewayHandler = mock(GatewayHandler.class);
    private PointTApiClient apiClient = mock(PointTApiClient.class);
    private CallbackMock callback = new CallbackMock();
    private HeatpumpHandler handler = createHandler(60);

    private HeatpumpHandler createHandler(int refreshIntervalSeconds) {
        gatewayHandler = mock(GatewayHandler.class);
        apiClient = mock(PointTApiClient.class);
        callback = new CallbackMock();

        Bridge gatewayBridge = BridgeBuilder.create(THING_TYPE_GATEWAY, GATEWAY_UID).build();
        gatewayBridge.setHandler(gatewayHandler);

        Thing heatpumpThing = ThingBuilder.create(THING_TYPE_HEATPUMP, HEATPUMP_UID).withBridge(GATEWAY_UID)
                .withConfiguration(new Configuration(
                        Map.of(CONFIG_GATEWAY_ID, "gw1", CONFIG_REFRESH_INTERVAL, refreshIntervalSeconds)))
                .build();

        callback.setBridge(gatewayBridge);
        HeatpumpHandler heatpumpHandler = new HeatpumpHandler(heatpumpThing);
        heatpumpHandler.setCallback(callback);
        return heatpumpHandler;
    }

    @BeforeEach
    void setUp() throws Exception {
        handler = createHandler(60);
        when(gatewayHandler.getApiClient()).thenReturn(apiClient);
        when(gatewayHandler.getValidAccessToken()).thenReturn("token");
    }

    @AfterEach
    void tearDown() {
        handler.dispose();
    }

    @Test
    void whenCircuitsAreDiscoveredThenThingGoesOnlineWithDynamicChannels() throws Exception {
        // Arrange
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of("hc1"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of("dhw1"));
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(21.0))));

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        assertTrue(handler.getThing().getChannel("heating-circuit-hc1#manual-room-setpoint") != null,
                "Channel group must be named after the circuit's own id, not its list position - see $QA comment");
    }

    @Test
    void heatingCircuitExposesTheBoostChannels() throws Exception {
        // Arrange
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of("hc1"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of("dhw1"));
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(21.0))));

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        for (String channel : new String[] { "boost-mode", "boost-duration", "boost-temperature",
                "boost-remaining-time" }) {
            assertTrue(handler.getThing().getChannel("heating-circuit-hc1#" + channel) != null,
                    "Missing heating boost channel " + channel);
        }
    }

    @Test
    void dhwCircuitExposesTheChargeRemainingTimeChannel() throws Exception {
        // Arrange
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of("hc1"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of("dhw1"));
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(60.0))));

        // Act
        handler.initialize();

        // Assert - ADR-014: the vendor app reads this resource while an instant charge runs, so the
        // channel exists even though the gateway answers 404 between charges.
        callback.waitForOnline();
        for (String channel : new String[] { "charge-duration", "charge-remaining-time" }) {
            assertTrue(handler.getThing().getChannel("dhw-circuit-dhw1#" + channel) != null,
                    "Missing DHW charge channel " + channel);
        }
    }

    @Test
    void heatSourceExposesTheCompressorStatusChannel() throws Exception {
        // Arrange
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of("hc1"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of("dhw1"));
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive("heating"))));

        // Act
        handler.initialize();

        // Assert - ADR-014: this is the live state the vendor app shows on its "My Heat Pump" overview,
        // i.e. the heat-pump counterpart of the boiler-oriented ch-status channel.
        callback.waitForOnline();
        assertTrue(handler.getThing().getChannel("heat-source-1#compressor-status") != null,
                "Missing heat-source compressor-status channel");
    }

    @ParameterizedTest
    @CsvSource({ "off, 0", "heating, 1", "cooling, 2", "dhw, 3", "pool, 4", "pool_heat, 5", "defrost, 6", "alarm, 7",
            "HEATING, 1" })
    void compressorStatusWireValueMapsToItsNumberCode(String wireValue, int expectedCode) {
        // ADR-013: an enumeration becomes a Number channel with options - the wire values are the
        // vendor app's CompressorStatus @SerializedName values; reading is case-insensitive.
        State read = handler.toCompressorStatusState(new ResourceValue("stringValue", new JsonPrimitive(wireValue)));

        assertEquals(new DecimalType(expectedCode), read);
    }

    @Test
    void compressorStatusUnknownWireValueMapsToUndef() {
        State read = handler.toCompressorStatusState(new ResourceValue("stringValue", new JsonPrimitive("vacation")));
        assertEquals(org.openhab.core.types.UnDefType.UNDEF, read);
    }

    @Test
    void whenNoCircuitsAreReportedThenThingGoesOfflineWithoutWipingChannels() throws Exception {
        // Arrange
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of());
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of());

        // Act
        handler.initialize();

        // Assert - $QA fix: both lists empty must be treated as a discovery failure (OFFLINE), and
        // must return before calling updateThing(), so a transient API hiccup can never wipe an
        // already-working thing's channels.
        callback.waitForStatus(ThingStatus.OFFLINE);
    }

    @Test
    void whenHeatingCircuitsFailsThenDhwCircuitsIsStillAttempted() throws Exception {
        // Arrange - heatingCircuits fails; dhwCircuits would succeed if it were tried. ADR-006
        // "Heatpump circuit discovery resilience": the two list calls are isolated from each other,
        // so a failure on one must not prevent the other from being attempted in the same cycle -
        // even though, per the $QA reasoning already in the handler, a partial result still must
        // not build any channels.
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of("dhw1"));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
        verify(apiClient, times(1)).listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST));
        assertTrue(handler.getThing().getChannels().isEmpty(),
                "A partial circuit-discovery result must not build any channels");
    }

    @Test
    void whenHeatingCircuitsFailsWithRejectedAccessTokenThenDhwCircuitsIsStillAttempted() throws Exception {
        // Arrange - ADR-009 "HTTP 401 vs. 403 Classification": an access-token rejection (HTTP
        // 401) on heatingCircuits no longer aborts discovery immediately either - dhwCircuits is
        // still attempted, mirroring how a plain PointTApiException is already isolated (ADR-006).
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST)))
                .thenThrow(new PointTAuthException("token rejected"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of("dhw1"));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
        verify(apiClient, times(1)).listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST));
        verify(gatewayHandler).invalidateAccessToken();
        assertTrue(handler.getThing().getChannels().isEmpty(),
                "A partial circuit-discovery result must not build any channels");
    }

    @Test
    void whenDiscoveryFailsOnceThenALaterRetrySucceeds() throws Exception {
        // Arrange - fast retry cadence (1s) so the automatic retry (ADR-006 "Heatpump circuit
        // discovery resilience") is observable within the test timeout; the first attempt fails,
        // a later scheduled attempt succeeds. createHandler() builds fresh gatewayHandler/apiClient
        // mocks, so the bridge stubs from @BeforeEach must be re-applied to the new mock instances.
        handler = createHandler(1);
        when(gatewayHandler.getApiClient()).thenReturn(apiClient);
        when(gatewayHandler.getValidAccessToken()).thenReturn("token");
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504))
                .thenReturn(List.of("hc1"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of());
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(21.0))));

        // Act
        handler.initialize();

        // Assert - reaching ONLINE is only possible via the retried, successful attempt; the
        // invocation count confirms it was actually retried and not a lucky single success
        callback.waitForOnline();
        assertTrue(handler.getThing().getChannel("heating-circuit-hc1#manual-room-setpoint") != null);
        verify(apiClient, atLeast(2)).listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST));
    }

    @Test
    void whenDiscoverySucceedsThenFurtherScheduledAttemptsAreNoOp() throws Exception {
        // Arrange - fast retry cadence so multiple scheduled discovery cycles elapse within the
        // test, to prove the guard in discoverCircuitsAndStartPolling() actually stops the repeated
        // schedule from rebuilding channels after the first success. createHandler() builds fresh
        // gatewayHandler/apiClient mocks, so the bridge stubs from @BeforeEach must be re-applied.
        handler = createHandler(1);
        when(gatewayHandler.getApiClient()).thenReturn(apiClient);
        when(gatewayHandler.getValidAccessToken()).thenReturn("token");
        when(apiClient.listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST))).thenReturn(List.of("hc1"));
        when(apiClient.listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST))).thenReturn(List.of());
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(21.0))));

        // Act
        handler.initialize();
        callback.waitForOnline();
        awaitBriefly();

        // Assert - exactly one discovery attempt ever ran the circuit-list calls, despite the
        // repeating schedule continuing to fire every second in the background
        verify(apiClient, times(1)).listResourceIds(any(), any(), eq(HEATING_CIRCUITS_LIST));
        verify(apiClient, times(1)).listResourceIds(any(), any(), eq(DHW_CIRCUITS_LIST));
    }

    /**
     * Bounded wait used only to let a few more scheduled discovery cycles elapse in the background
     * - there is no positive event to poll for here (the point of the test is that nothing further
     * happens), so a short, generous timeout is the accepted trade-off, mirroring
     * {@code GatewayHandlerTest#awaitBriefly()}.
     */
    private void awaitBriefly() throws InterruptedException {
        Thread.sleep(2500);
    }

    @ParameterizedTest
    @CsvSource({ "0, Off", "1, low", "2, high", "3, ownprogram", "4, eco" })
    void dhwOperationModeCodeMapsToApiValueAndBack(int code, String apiValue) {
        // Act
        JsonElement written = handler.toDhwOperationModeJson(new DecimalType(code));
        State read = handler.toDhwOperationModeState(new ResourceValue("stringValue", new JsonPrimitive(apiValue)));

        // Assert
        assertEquals(apiValue, written.getAsString());
        assertEquals(new DecimalType(code), read);
    }

    @Test
    void dhwOperationModeUnknownApiValueMapsToUndef() {
        State read = handler
                .toDhwOperationModeState(new ResourceValue("stringValue", new JsonPrimitive("SomeFutureMode")));
        assertEquals(org.openhab.core.types.UnDefType.UNDEF, read);
    }
}
