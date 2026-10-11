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
import static org.junit.jupiter.api.Assertions.fail;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CONFIG_GATEWAY_ID;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.AWAY_MODE_ENABLED;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.OUTDOOR_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.SILENT_MODE_ENABLED;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_ACCOUNT;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.THING_TYPE_GATEWAY;

import java.util.Map;
import java.util.Optional;

import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.openhab.binding.boschthermotechnology.internal.mock.CallbackMock;
import org.openhab.core.config.core.Configuration;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingUID;
import org.openhab.core.thing.binding.builder.BridgeBuilder;

import com.google.gson.JsonPrimitive;

/**
 * Unit tests for {@link GatewayHandler}: the happy path (poll succeeds, thing goes ONLINE), the
 * error path (poll fails, thing goes OFFLINE), the partial-failure path (one bound system
 * resource fails but the bridge still reaches ONLINE and still triggers child discovery - the
 * ADR-006 "Poll-cycle resilience" decision, see {@code docs/changes/resilient-resource-polling/}),
 * and specifically the {@code updateStatus} override that triggers child-thing discovery - this is
 * a self-caught fix from the ADR-006 implementation (see the class Javadoc) and is exactly the
 * kind of regression a $QA test should pin down: it must fire once on the OFFLINE-to-ONLINE
 * transition, and must not re-fire on every subsequent already-ONLINE poll cycle.
 *
 * @author Bernd Weymann - Initial contribution
 */
class GatewayHandlerTest {

    private static final ThingUID ACCOUNT_UID = new ThingUID(THING_TYPE_ACCOUNT, "acc1");
    private static final ThingUID GATEWAY_UID = new ThingUID(THING_TYPE_GATEWAY, ACCOUNT_UID, "gw1");

    private AccountBridgeHandler accountHandler = mock(AccountBridgeHandler.class);
    private PointTApiClient apiClient = mock(PointTApiClient.class);
    private CallbackMock callback = new CallbackMock();
    private GatewayHandler handler = createHandler();

    private GatewayHandler createHandler() {
        accountHandler = mock(AccountBridgeHandler.class);
        apiClient = mock(PointTApiClient.class);
        callback = new CallbackMock();

        Bridge accountBridge = BridgeBuilder.create(THING_TYPE_ACCOUNT, ACCOUNT_UID).build();
        accountBridge.setHandler(accountHandler);

        Bridge gatewayBridge = BridgeBuilder.create(THING_TYPE_GATEWAY, GATEWAY_UID).withBridge(ACCOUNT_UID)
                .withConfiguration(new Configuration(Map.of(CONFIG_GATEWAY_ID, "gw1"))).build();

        callback.setBridge(accountBridge);
        // The Local API client and its token storage are unused in these tests: the configuration
        // leaves apiSource at its CLOUD default, so the source decision never reaches the Local API
        // (ADR-016). Both are therefore plain mocks.
        GatewayHandler gatewayHandler = new GatewayHandler(gatewayBridge, mock(HttpClient.class), mock(Storage.class));
        gatewayHandler.setCallback(callback);
        return gatewayHandler;
    }

    @BeforeEach
    void setUp() throws Exception {
        handler = createHandler();
        when(accountHandler.getApiClient()).thenReturn(apiClient);
        when(accountHandler.getValidAccessToken()).thenReturn("token");
        // GatewayHandler.fetchGatewayProperties() reads serialId/firmware/hardware through
        // getResource(), not through the polling path's tryGetResource(); without this stub the mock
        // returns null and the scheduled metadata refresh dies with an NPE, which shows up as executor
        // WARN noise in every test of this class.
        when(apiClient.getResource(any(), any(), any()))
                .thenReturn(new ResourceDto("x", "stringValue", 0, new JsonPrimitive("test-value")));
    }

    /**
     * Stubs every resource to answer the same String value. Two paths need an exception, because a
     * String is not a valid answer for them: the outdoor temperature is read as a number (a String
     * would make its reader throw, which the poll loop reports as a WARN), so it gets a float value.
     * The specific stubbing must come after the catch-all one - Mockito uses the last matching stub.
     */
    private void givenEveryResourceAnswersString(String value) throws Exception {
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 1, new JsonPrimitive(value))));
        when(apiClient.tryGetResource(any(), any(), eq(OUTDOOR_TEMPERATURE)))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(12.3))));
    }

    @AfterEach
    void tearDown() {
        handler.dispose();
    }

    @Test
    void whenAllSystemResourcesResolveThenThingGoesOnline() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(12.3))));

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
    }

    @Test
    void whenApiCallFailsThenThingGoesOfflineWithCommunicationError() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenThrow(new PointTApiException("boom", HttpStatus.INTERNAL_SERVER_ERROR_500));

        // Act
        handler.initialize();

        // Assert
        callback.waitForStatus(ThingStatus.OFFLINE);
    }

    @Test
    void whenSomeSystemResourcesFailThenThingStillGoesOnlineAndTriggersDiscovery() throws Exception {
        // Arrange - one bound system resource fails, the rest succeed. Per ADR-006 "Poll-cycle
        // resilience" this single failure must neither block the ONLINE transition nor the child
        // discovery scan it triggers - this is the exact live failure mode that motivated that
        // decision (a transient 504 on outdoor_t1 previously kept the whole bridge OFFLINE forever).
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(12.3))));
        when(apiClient.tryGetResource(any(), any(), eq(OUTDOOR_TEMPERATURE)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));

        java.util.concurrent.atomic.AtomicInteger scanCount = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch firstScan = new java.util.concurrent.CountDownLatch(1);
        handler.setChildDiscoveryScanTrigger(() -> {
            scanCount.incrementAndGet();
            firstScan.countDown();
        });

        // Act
        handler.initialize();

        // Assert
        callback.waitForOnline();
        if (!firstScan.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
            fail("Child discovery scan was not triggered despite the bridge reaching ONLINE");
        }
        assertEquals(1, scanCount.get());
    }

    /**
     * Regression for the live finding of 2026-10-08: the gateway's channels live in the channel groups
     * {@code system}/{@code notifications} (thing-types.xml), but the handler used the bare channel ids,
     * so every polled value was dropped silently. States must arrive on the group-qualified channels.
     */
    @Test
    void polledValuesArriveOnGroupQualifiedChannels() throws Exception {
        when(apiClient.tryGetResource(any(), any(), any()))
                .thenReturn(Optional.of(new ResourceDto("x", "floatValue", 0, new JsonPrimitive(11.2))));

        handler.initialize();
        callback.waitForOnline();

        for (String[] channel : new String[][] { { "system", "outdoor-temperature" }, { "system", "away-mode-enabled" },
                { "system", "silent-mode-enabled" }, { "system", "season-optimizer-mode" },
                { "system", "holiday-mode-active" }, { "notifications", "active" } }) {
            String uid = new ChannelUID(GATEWAY_UID, channel[0], channel[1]).getAsString();
            if (callback.getState(uid) == null) {
                fail("No state update arrived on " + uid);
            }
        }
    }

    @Test
    void commandOnGroupQualifiedChannelIsWrittenToTheGateway() throws Exception {
        givenEveryResourceAnswersString("off");
        handler.initialize();
        callback.waitForOnline();

        handler.handleCommand(new ChannelUID(GATEWAY_UID, "system", "away-mode-enabled"), OnOffType.ON);

        verify(apiClient).putResource(eq("token"), eq("gw1"), eq(AWAY_MODE_ENABLED), any());
    }

    /**
     * ADR-014: {@code system/silentMode/enabled} declares {@code allowedValues} {@code ["off","auto","on"]}
     * (observed live 2026-10-09). A {@code Switch} cannot express three states, and the pre-ADR-014
     * mapping treated {@code auto} as OFF - reporting an actively noise-reducing pump as inactive.
     */
    @Test
    void silentModeAutoIsReportedAsOn() throws Exception {
        // Arrange
        givenEveryResourceAnswersString("auto");

        // Act
        handler.initialize();
        callback.waitForOnline();

        // Assert
        String silentModeChannel = new ChannelUID(GATEWAY_UID, "system", "silent-mode-enabled").getAsString();
        assertEquals(OnOffType.ON, callback.getState(silentModeChannel));
    }

    /**
     * ADR-014: {@code system/silentMode/enabled} declares {@code allowedValues} {@code ["off","auto","on"]}
     * (observed live 2026-10-09) and the vendor app writes it with a {@code PutStringModel} - i.e.
     * {@code {"value":"on"}}, never a JSON boolean.
     */
    @Test
    void silentModeCommandIsWrittenAsStringToken() throws Exception {
        // Arrange
        givenEveryResourceAnswersString("off");
        handler.initialize();
        callback.waitForOnline();

        // Act
        handler.handleCommand(new ChannelUID(GATEWAY_UID, "system", "silent-mode-enabled"), OnOffType.ON);

        // Assert
        verify(apiClient).putResource(eq("token"), eq("gw1"), eq(SILENT_MODE_ENABLED), eq(new JsonPrimitive("on")));
    }

    @Test
    void whenGatewayFirstReachesOnlineThenChildDiscoveryScanIsTriggeredExactlyOnce() throws Exception {
        // Arrange - call the protected updateStatus(...) override directly (this test class is in
        // the same package, so this is a normal protected-access call, not reflection) to drive the
        // OFFLINE-to-ONLINE transition deterministically, without depending on the async poll timing
        // that handler.initialize() would otherwise introduce.
        java.util.concurrent.atomic.AtomicInteger scanCount = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.CountDownLatch firstScan = new java.util.concurrent.CountDownLatch(1);
        handler.setChildDiscoveryScanTrigger(() -> {
            scanCount.incrementAndGet();
            firstScan.countDown();
        });

        // Act - first transition into ONLINE must trigger exactly one scan.
        handler.updateStatus(ThingStatus.ONLINE, org.openhab.core.thing.ThingStatusDetail.NONE, null);
        if (!firstScan.await(5, java.util.concurrent.TimeUnit.SECONDS)) {
            fail("Child discovery scan was not triggered on the ONLINE transition");
        }
        assertEquals(1, scanCount.get());

        // Act - a second updateStatus(ONLINE, ...) call while already ONLINE (mirrors what a
        // successful poll cycle does on every iteration) must NOT re-trigger discovery - this is
        // the exact regression covered by the self-caught bug documented on the class Javadoc.
        handler.updateStatus(ThingStatus.ONLINE, org.openhab.core.thing.ThingStatusDetail.NONE, null);
        awaitBriefly();

        // Assert
        assertEquals(1, scanCount.get());
    }

    /**
     * Bounded wait used only to give the scheduler a chance to run a task that must NOT happen -
     * there is no positive event to poll for in a negative assertion, so a short, generous timeout
     * is the accepted trade-off (mirrors what {@code Awaitility}'s {@code pollDelay}/{@code during}
     * do internally; this binding does not currently have Awaitility as a test dependency).
     */
    private void awaitBriefly() throws InterruptedException {
        Thread.sleep(300);
    }
}
