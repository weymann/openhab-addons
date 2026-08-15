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
package org.openhab.binding.boschthermotechnology.internal.handler.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.api.PointTAuthException;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.openhab.binding.boschthermotechnology.internal.handler.PointTAccessProvider;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonPrimitive;

/**
 * Unit tests for {@link ResourcePollingSupport#poll()}: per-binding failure isolation - the
 * ADR-006 "Poll-cycle resilience" decision this class implements. A {@link PointTApiException} on
 * one bound resource must not prevent the others from being polled, must set only that resource's
 * channel to {@link UnDefType#UNDEF}, and must only push the Thing {@code OFFLINE} once every
 * binding in the cycle has failed; a {@link PointTAuthException} is the one failure that still
 * aborts the remaining bindings immediately (see {@code docs/changes/resilient-resource-polling/}).
 *
 * <p>
 * {@code @SuppressWarnings("null")}: Mockito is not designed with null type annotations in mind,
 * so combining it with this {@code @NonNullByDefault} test class produces "unsafe interpretation"
 * compiler advisories with no null-safety benefit - see {@code rules/testing-rules.md}.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class ResourcePollingSupportTest {

    private static final String GATEWAY_ID = "gw1";
    private static final String CHANNEL_A = "channelA";
    private static final String CHANNEL_B = "channelB";
    private static final String PATH_A = "/resource/a";
    private static final String PATH_B = "/resource/b";

    private record StatusUpdate(ThingStatus status, ThingStatusDetail detail, @Nullable String description) {
    }

    private PointTAccessProvider accessProvider = mock(PointTAccessProvider.class);
    private PointTApiClient apiClient = mock(PointTApiClient.class);
    private Map<String, State> states = new HashMap<>();
    private List<StatusUpdate> statusUpdates = new ArrayList<>();
    private ResourcePollingSupport support = createSupport();

    private ResourcePollingSupport createSupport() {
        accessProvider = mock(PointTAccessProvider.class);
        apiClient = mock(PointTApiClient.class);
        states = new HashMap<>();
        statusUpdates = new ArrayList<>();

        List<ChannelResourceBinding> bindings = List.of(
                ChannelResourceBinding.readOnly(CHANNEL_A, PATH_A, StateMappers::rawString),
                ChannelResourceBinding.readOnly(CHANNEL_B, PATH_B, StateMappers::rawString));

        return new ResourcePollingSupport(states::put,
                (status, detail, description) -> statusUpdates.add(new StatusUpdate(status, detail, description)),
                accessProvider, GATEWAY_ID, bindings);
    }

    @BeforeEach
    void setUp() throws Exception {
        support = createSupport();
        when(accessProvider.getValidAccessToken()).thenReturn("token");
        when(accessProvider.getApiClient()).thenReturn(apiClient);
    }

    @Test
    void whenAllBindingsSucceedThenAllChannelsUpdatedAndThingOnline() throws Exception {
        // Arrange
        when(apiClient.getResource(any(), any(), eq(PATH_A)))
                .thenReturn(new ResourceDto("a", "stringValue", 0, new JsonPrimitive("valueA")));
        when(apiClient.getResource(any(), any(), eq(PATH_B)))
                .thenReturn(new ResourceDto("b", "stringValue", 0, new JsonPrimitive("valueB")));

        // Act
        support.poll();

        // Assert
        assertEquals(new StringType("valueA"), states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
    }

    @Test
    void whenOneBindingFailsThenOthersStillPolledAndThingStaysOnline() throws Exception {
        // Arrange
        when(apiClient.getResource(any(), any(), eq(PATH_A)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));
        when(apiClient.getResource(any(), any(), eq(PATH_B)))
                .thenReturn(new ResourceDto("b", "stringValue", 0, new JsonPrimitive("valueB")));

        // Act
        support.poll();

        // Assert - the failing binding's channel goes UNDEF, the other is updated normally
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));

        // Assert - at least one binding succeeded, so the Thing stays ONLINE
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
    }

    @Test
    void whenEveryBindingFailsThenThingGoesOfflineWithCommunicationError() throws Exception {
        // Arrange
        when(apiClient.getResource(any(), any(), eq(PATH_A)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));
        when(apiClient.getResource(any(), any(), eq(PATH_B)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));

        // Act
        support.poll();

        // Assert
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_B));
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.OFFLINE, statusUpdates.get(0).status());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, statusUpdates.get(0).detail());
    }

    @Test
    void whenStateReaderThrowsRuntimeExceptionThenOthersStillPolledAndThingStaysOnline() throws Exception {
        // Arrange - regression test for the dhwCircuits/{id}/charge incident (2026-08-15): a
        // buggy stateReader (e.g. StateMappers.onOff() on an unexpected value type) must not kill
        // the whole poll cycle. TODO ($Release): once every stateReader() in every handler's
        // bindings is confirmed to only throw PointTApiException/PointTAuthException, this test
        // - and the RuntimeException catch in poll() it exercises - should be removed.
        ResourcePollingSupport supportWithFaultyReader = new ResourcePollingSupport(states::put,
                (status, detail, description) -> statusUpdates.add(new StatusUpdate(status, detail, description)),
                accessProvider, GATEWAY_ID, List.of(ChannelResourceBinding.readOnly(CHANNEL_A, PATH_A, value -> {
                    throw new NumberFormatException("not a number");
                }), ChannelResourceBinding.readOnly(CHANNEL_B, PATH_B, StateMappers::rawString)));

        when(apiClient.getResource(any(), any(), eq(PATH_A)))
                .thenReturn(new ResourceDto("a", "stringValue", 0, new JsonPrimitive("stop")));
        when(apiClient.getResource(any(), any(), eq(PATH_B)))
                .thenReturn(new ResourceDto("b", "stringValue", 0, new JsonPrimitive("valueB")));

        // Act
        supportWithFaultyReader.poll();

        // Assert - the throwing binding's channel goes UNDEF, the other is updated normally
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));

        // Assert - at least one binding succeeded, so the Thing still goes ONLINE instead of
        // getting stuck at UNKNOWN forever
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
    }

    @Test
    void whenAccessTokenRejectedMidCycleThenRemainingBindingsAreNotAttempted() throws Exception {
        // Arrange - the first binding's fetch rejects the token; the second must never be called
        when(apiClient.getResource(any(), any(), eq(PATH_A))).thenThrow(new PointTAuthException("token rejected"));

        // Act
        support.poll();

        // Assert - only the OFFLINE status update from the aborted cycle, no channel states at all
        assertEquals(0, states.size());
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.OFFLINE, statusUpdates.get(0).status());
        assertEquals(ThingStatusDetail.COMMUNICATION_ERROR, statusUpdates.get(0).detail());

        verify(apiClient, never()).getResource(any(), any(), eq(PATH_B));
        verify(accessProvider).invalidateAccessToken();
    }
}
