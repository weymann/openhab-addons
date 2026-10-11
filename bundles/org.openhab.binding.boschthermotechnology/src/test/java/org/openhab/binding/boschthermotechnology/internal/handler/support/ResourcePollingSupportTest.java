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
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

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
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * Unit tests for {@link ResourcePollingSupport#poll()}: per-binding failure isolation - the
 * ADR-006 "Poll-cycle resilience" decision this class implements. A {@link PointTApiException} on
 * one bound resource must not prevent the others from being polled, must set only that resource's
 * channel to {@link UnDefType#UNDEF}, and must only push the Thing {@code OFFLINE} once every
 * binding in the cycle has failed. Per ADR-009 "HTTP 401 vs. 403 Classification",
 * {@link PointTAuthException} (HTTP 401) gets the exact same isolation - it still invalidates the
 * access token, but no longer aborts the remaining bindings either (see
 * {@code docs/changes/resilient-resource-polling/} and
 * {@code docs/changes/per-resource-auth-error-isolation/}).
 *
 * <p>
 * ADR-014 "Resource Envelope, Resource Absence and Gateway-Declared Units" added the payload
 * resolution for list resources ({@code value} -> {@code references} -> {@code values}), the
 * HTTP-404 handling and the unsupported-resource threshold covered here: every test stubs
 * {@link PointTApiClient#tryGetResource} rather than {@link PointTApiClient#getResource}, because a
 * 404 is the gateway's way of saying "this resource does not exist here" - see that ADR for the
 * rules these tests pin down. ADR-015 "HTTP 403 Is a Definitive Resource Answer, Like HTTP 404"
 * extended the same treatment to HTTP 403, which is why several tests here stub a
 * {@link HttpStatus#FORBIDDEN_403} {@link PointTApiException} instead of an absent resource.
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

    private ThingStatusUpdater statusCollector() {
        return (status, detail, description) -> statusUpdates.add(new StatusUpdate(status, detail, description));
    }

    private ResourcePollingSupport createSupport() {
        return createSupport(ChannelResourceBinding.readOnly(CHANNEL_A, PATH_A, StateMappers::rawString));
    }

    private ResourcePollingSupport createSupport(ChannelResourceBinding bindingA) {
        accessProvider = mock(PointTAccessProvider.class);
        apiClient = mock(PointTApiClient.class);
        states = new HashMap<>();
        statusUpdates = new ArrayList<>();

        List<ChannelResourceBinding> bindings = List.of(bindingA,
                ChannelResourceBinding.readOnly(CHANNEL_B, PATH_B, StateMappers::rawString));

        return new ResourcePollingSupport(states::put, statusCollector(), accessProvider, GATEWAY_ID, bindings);
    }

    private ResourcePollingSupport createWritableSupport() {
        List<ChannelResourceBinding> bindings = List.of(ChannelResourceBinding.readWrite(CHANNEL_A, PATH_A,
                StateMappers::onOff, CommandWriters.onOffTokens("start", "stop")));
        return new ResourcePollingSupport(states::put, statusCollector(), accessProvider, GATEWAY_ID, bindings);
    }

    /** Stubs a resource the gateway answers with HTTP 200 and a usable payload. */
    private void stubResource(String path, ResourceDto resource) throws Exception {
        when(apiClient.tryGetResource(any(), any(), eq(path))).thenReturn(Optional.of(resource));
    }

    /** Stubs a resource the gateway answers with HTTP 404 - {@code tryGetResource}'s "not present". */
    private void stubAbsent(String path) throws Exception {
        when(apiClient.tryGetResource(any(), any(), eq(path))).thenReturn(Optional.empty());
    }

    /** Stubs a resource this account is not permitted to read - HTTP 403, see ADR-015. */
    private void stubForbidden(String path) throws Exception {
        when(apiClient.tryGetResource(any(), any(), eq(path))).thenThrow(
                new PointTApiException("User is unauthorized to access this resource", HttpStatus.FORBIDDEN_403));
    }

    private void stubStringResource(String path, String value) throws Exception {
        stubResource(path, new ResourceDto(value, "stringValue", 0, new JsonPrimitive(value)));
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
        stubStringResource(PATH_A, "valueA");
        stubStringResource(PATH_B, "valueB");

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
        when(apiClient.tryGetResource(any(), any(), eq(PATH_A)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));
        stubStringResource(PATH_B, "valueB");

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
        when(apiClient.tryGetResource(any(), any(), eq(PATH_A)))
                .thenThrow(new PointTApiException("Gateway Timeout", HttpStatus.GATEWAY_TIMEOUT_504));
        when(apiClient.tryGetResource(any(), any(), eq(PATH_B)))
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
        ResourcePollingSupport supportWithFaultyReader = new ResourcePollingSupport(states::put, statusCollector(),
                accessProvider, GATEWAY_ID, List.of(ChannelResourceBinding.readOnly(CHANNEL_A, PATH_A, value -> {
                    throw new NumberFormatException("not a number");
                }), ChannelResourceBinding.readOnly(CHANNEL_B, PATH_B, StateMappers::rawString)));

        stubStringResource(PATH_A, "stop");
        stubStringResource(PATH_B, "valueB");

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
    void whenAccessTokenRejectedMidCycleThenRemainingBindingsAreStillAttempted() throws Exception {
        // Arrange - ADR-009: an HTTP 401 (PointTAuthException) on one binding no longer aborts the
        // cycle - the regression this guards against is the 2026-08-15 energy-monitoring incident,
        // where a 403 on the first bound resource (misclassified as an auth failure before ADR-009)
        // prevented two other, possibly-working resources from ever being attempted.
        when(apiClient.tryGetResource(any(), any(), eq(PATH_A))).thenThrow(new PointTAuthException("token rejected"));
        stubStringResource(PATH_B, "valueB");

        // Act
        support.poll();

        // Assert - the rejected binding's channel goes UNDEF, the other is still attempted and
        // updated normally, and the token is invalidated despite the cycle continuing
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
        verify(apiClient).tryGetResource(any(), any(), eq(PATH_B));
        verify(accessProvider).invalidateAccessToken();

        // Assert - at least one binding succeeded, so the Thing still goes ONLINE
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
    }

    @Test
    void whenEveryBindingFailsWithRejectedAccessTokenThenThingGoesOfflineWithCommunicationError() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(PATH_A))).thenThrow(new PointTAuthException("token rejected"));
        when(apiClient.tryGetResource(any(), any(), eq(PATH_B))).thenThrow(new PointTAuthException("token rejected"));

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
    void whenResourceAnswersWithoutValueThenChannelIsNullAndThingStaysOnline() throws Exception {
        // Arrange
        stubResource(PATH_A, new ResourceDto("a", "floatValue", 0, null));
        stubStringResource(PATH_B, "valueB");

        // Act
        support.poll();

        // Assert
        assertEquals(UnDefType.NULL, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
    }

    @Test
    void whenRefEnumResourceCarriesReferencesThenTheyAreUsedAsValue() throws Exception {
        // Arrange
        ResourceDto listResource = new ResourceDto("a", "refEnum", 0, null);
        JsonArray entries = new JsonArray();
        entries.add("/notifications/n1");
        listResource.references = entries;
        stubResource(PATH_A, listResource);
        stubStringResource(PATH_B, "valueB");

        // Act
        support.poll();

        // Assert
        assertEquals(new StringType(entries.toString()), states.get(CHANNEL_A));
    }

    @Test
    void whenListResourceCarriesValuesThenTheyAreUsedAsValue() throws Exception {
        // Arrange - ADR-014: the 2026-10-09 capture shows /holidayMode/activeModes answering
        // {"type":"arrayData","values":[""]} and /notifications answering
        // {"type":"errorList","values":[]} - neither carries "value" nor "references", so before
        // ADR-014 both channels were published as NULL although the gateway answered 200.
        ResourceDto listResource = new ResourceDto("a", "arrayData", 0, null);
        JsonArray values = new JsonArray();
        values.add("");
        listResource.values = values;
        stubResource(PATH_A, listResource);
        stubStringResource(PATH_B, "valueB");

        // Act
        support.poll();

        // Assert
        assertEquals(new StringType(values.toString()), states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
    }

    @Test
    void whenResourceIsAbsentThenChannelIsUndefWithoutAFailureMessage() throws Exception {
        // Arrange - ADR-014: an answered HTTP 404 is the gateway's definitive "this resource does
        // not exist here", not a communication failure
        stubAbsent(PATH_A);
        stubStringResource(PATH_B, "valueB");

        // Act
        support.poll();

        // Assert
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
        assertEquals(ThingStatusDetail.NONE, statusUpdates.get(0).detail());
    }

    @Test
    void whenEveryResourceAnswersNotFoundThenThingStaysOnline() throws Exception {
        // Arrange - the gateway answered every request, it is simply not offering those resources
        stubAbsent(PATH_A);
        stubAbsent(PATH_B);

        // Act
        support.poll();

        // Assert
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_B));
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
    }

    @Test
    void whenOptionalResourceIsAbsentThenItIsStillPolledInLaterCycles() throws Exception {
        // Arrange - boostRemainingTime only exists while the boost runs (ADR-014)
        ResourcePollingSupport optionalSupport = createSupport(
                ChannelResourceBinding.readOnly(CHANNEL_A, PATH_A, StateMappers::rawString).asOptional());
        when(accessProvider.getValidAccessToken()).thenReturn("token");
        when(accessProvider.getApiClient()).thenReturn(apiClient);
        stubAbsent(PATH_A);
        stubStringResource(PATH_B, "valueB");

        // Act - one cycle more than the threshold for non-optional resources
        for (int cycle = 0; cycle < 4; cycle++) {
            optionalSupport.poll();
        }

        // Assert
        verify(apiClient, times(4)).tryGetResource(any(), any(), eq(PATH_A));
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
    }

    @Test
    void whenResourceIsAbsentInThreeConsecutiveCyclesThenItIsNoLongerPolled() throws Exception {
        // Arrange
        stubAbsent(PATH_A);
        stubStringResource(PATH_B, "valueB");

        // Act
        for (int cycle = 0; cycle < 4; cycle++) {
            support.poll();
        }

        // Assert - fetched in the first three cycles, dropped from the fourth on
        verify(apiClient, times(3)).tryGetResource(any(), any(), eq(PATH_A));
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
    }

    @Test
    void whenResourceIsAbsentTwiceThenPresentAgainThenItKeepsBeingPolled() throws Exception {
        // Arrange - a transient 404 must not disable a working channel permanently (the same
        // capture as the observed HTTP 504 storm, so flaky gateway answers are a real case)
        stubAbsent(PATH_A);
        stubStringResource(PATH_B, "valueB");
        support.poll();
        support.poll();

        // Act
        stubStringResource(PATH_A, "valueA");
        support.poll();
        support.poll();

        // Assert
        verify(apiClient, times(4)).tryGetResource(any(), any(), eq(PATH_A));
        assertEquals(new StringType("valueA"), states.get(CHANNEL_A));
    }

    @Test
    void whenResourceAnswersForbiddenThenChannelIsUndefAndThingStaysOnline() throws Exception {
        // Arrange - ADR-015: HTTP 403 means the account may not read this resource. The gateway did
        // answer, so this is a resource condition, not a communication failure - the same Thing-status
        // treatment an answered 404 gets (ADR-014).
        stubForbidden(PATH_A);
        stubStringResource(PATH_B, "valueB");

        // Act
        support.poll();

        // Assert
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
        assertEquals(1, statusUpdates.size());
        assertEquals(ThingStatus.ONLINE, statusUpdates.get(0).status());
        assertEquals(ThingStatusDetail.NONE, statusUpdates.get(0).detail());
    }

    @Test
    void whenResourceAnswersForbiddenInThreeConsecutiveCyclesThenItIsNoLongerPolled() throws Exception {
        // Arrange - a permission gap does not go away by retrying, so the resource must stop
        // consuming a request per cycle exactly like a 404 one does (ADR-015)
        stubForbidden(PATH_A);
        stubStringResource(PATH_B, "valueB");

        // Act
        for (int cycle = 0; cycle < 4; cycle++) {
            support.poll();
        }

        // Assert - fetched in the first three cycles, dropped from the fourth on
        verify(apiClient, times(3)).tryGetResource(any(), any(), eq(PATH_A));
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
        assertEquals(new StringType("valueB"), states.get(CHANNEL_B));
    }

    @Test
    void whenOptionalResourceAnswersForbiddenThreeTimesThenItIsNoLongerPolled() throws Exception {
        // Arrange - ADR-015: "optionally absent" covers a resource that comes and goes (404), not a
        // resource this account is not allowed to read - a 403 counts for optional resources too
        ResourcePollingSupport optionalSupport = createSupport(
                ChannelResourceBinding.readOnly(CHANNEL_A, PATH_A, StateMappers::rawString).asOptional());
        when(accessProvider.getValidAccessToken()).thenReturn("token");
        when(accessProvider.getApiClient()).thenReturn(apiClient);
        stubForbidden(PATH_A);
        stubStringResource(PATH_B, "valueB");

        // Act - one cycle more than the threshold, the same shape as the 404 test above
        for (int cycle = 0; cycle < 4; cycle++) {
            optionalSupport.poll();
        }

        // Assert
        verify(apiClient, times(3)).tryGetResource(any(), any(), eq(PATH_A));
        assertEquals(UnDefType.UNDEF, states.get(CHANNEL_A));
    }

    @Test
    void whenResourceAnswersForbiddenTwiceThenPresentAgainThenItKeepsBeingPolled() throws Exception {
        // Arrange - a transient 403 (e.g. a permission that is granted between cycles) must not
        // disable a working channel permanently
        stubForbidden(PATH_A);
        stubStringResource(PATH_B, "valueB");
        support.poll();
        support.poll();

        // Act
        stubStringResource(PATH_A, "valueA");
        support.poll();
        support.poll();

        // Assert
        verify(apiClient, times(4)).tryGetResource(any(), any(), eq(PATH_A));
        assertEquals(new StringType("valueA"), states.get(CHANNEL_A));
    }

    @Test
    void whenCommandArrivesForAnUnsupportedChannelThenNothingIsWritten() throws Exception {
        // Arrange - three 404 cycles mark the resource as unsupported (ADR-014)
        ResourcePollingSupport writable = createWritableSupport();
        when(accessProvider.getValidAccessToken()).thenReturn("token");
        when(accessProvider.getApiClient()).thenReturn(apiClient);
        stubAbsent(PATH_A);
        for (int cycle = 0; cycle < 3; cycle++) {
            writable.poll();
        }

        // Act
        writable.handleCommand(CHANNEL_A, OnOffType.ON);

        // Assert
        verify(apiClient, never()).putResource(any(), any(), any(), any(JsonElement.class));
    }

    @Test
    void whenCommandArrivesForAForbiddenChannelThenNothingIsWritten() throws Exception {
        // Arrange - ADR-015: after three 403 cycles the channel counts as unsupported, so a write
        // must not be attempted either
        ResourcePollingSupport writable = createWritableSupport();
        when(accessProvider.getValidAccessToken()).thenReturn("token");
        when(accessProvider.getApiClient()).thenReturn(apiClient);
        stubForbidden(PATH_A);
        for (int cycle = 0; cycle < 3; cycle++) {
            writable.poll();
        }

        // Act
        writable.handleCommand(CHANNEL_A, OnOffType.ON);

        // Assert
        verify(apiClient, never()).putResource(any(), any(), any(), any(JsonElement.class));
    }

    @Test
    void whenCommandWrittenThenTokenIsPutAndReadBackIsScheduled() throws Exception {
        // Arrange
        ResourcePollingSupport writable = createWritableSupport();
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        writable.start(scheduler, 60);

        // Act
        writable.handleCommand(CHANNEL_A, OnOffType.ON);

        // Assert
        verify(apiClient).putResource(eq("token"), eq(GATEWAY_ID), eq(PATH_A), eq(new JsonPrimitive("start")));
        verify(scheduler).schedule(any(Runnable.class), eq(2L), eq(TimeUnit.SECONDS));
        verify(scheduler).schedule(any(Runnable.class), eq(10L), eq(TimeUnit.SECONDS));
        assertEquals(0, statusUpdates.size());
    }

    @Test
    void whenWriteFailsThenThingStatusIsNotChangedAndReadBackIsStillScheduled() throws Exception {
        // Arrange
        ResourcePollingSupport writable = createWritableSupport();
        ScheduledExecutorService scheduler = mock(ScheduledExecutorService.class);
        writable.start(scheduler, 60);
        org.mockito.Mockito.doThrow(new PointTApiException("boom", HttpStatus.BAD_REQUEST_400)).when(apiClient)
                .putResource(any(), any(), any(), any(JsonElement.class));

        // Act
        writable.handleCommand(CHANNEL_A, OnOffType.OFF);

        // Assert
        assertEquals(0, statusUpdates.size());
        verify(scheduler).schedule(any(Runnable.class), eq(2L), eq(TimeUnit.SECONDS));
    }

    @Test
    void whenCommandCannotBeMappedThenNothingIsWritten() throws Exception {
        // Arrange
        ResourcePollingSupport writable = createWritableSupport();

        // Act
        writable.handleCommand(CHANNEL_A, new StringType("nope"));

        // Assert
        verify(apiClient, never()).putResource(any(), any(), any(), any(JsonElement.class));
    }
}
