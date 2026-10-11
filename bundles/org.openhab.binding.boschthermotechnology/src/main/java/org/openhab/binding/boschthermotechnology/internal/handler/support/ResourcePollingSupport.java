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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.api.PointTAuthException;
import org.openhab.binding.boschthermotechnology.internal.api.ResourceApi;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.openhab.binding.boschthermotechnology.internal.handler.PointTAccessProvider;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;

/**
 * The {@link ResourcePollingSupport} class implements the poll-loop / write-command logic every
 * one of this binding's nine handlers needs (the {@code gateway} bridge and its eight ADR-005
 * child things), driven declaratively by a {@link List} of {@link ChannelResourceBinding}s
 * supplied by the handler.
 *
 * <p>
 * This logic previously existed only once, hardcoded into {@code GatewayHandler}. ADR-006 factors
 * it out via composition rather than a shared abstract base class, because {@code GatewayHandler}
 * (a {@code BaseBridgeHandler}) and the eight child handlers (plain {@code BaseThingHandler}s)
 * cannot share a common handler superclass in openHAB - each handler constructs one instance of
 * this class in {@code initialize()} and delegates {@code handleCommand()}/{@code dispose()} to
 * it, passing method references to its own (inherited) {@code updateState}/{@code updateStatus}.
 *
 * <p>
 * ADR-014 "Resource Envelope, Resource Absence and Gateway-Declared Units" added the payload
 * resolution for list resources, the HTTP 404 handling and the pass-through of the gateway-declared
 * unit to the readers - see {@link #poll()} for the resulting contract.
 *
 * <p>
 * ADR-015 "HTTP 403 Is a Definitive Resource Answer, Like HTTP 404" extended that absence handling to
 * HTTP 403, so a resource this account is not permitted to read also stops consuming a request per
 * cycle - see {@link #handleForbiddenResource}.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class ResourcePollingSupport {

    private final Logger logger = LoggerFactory.getLogger(ResourcePollingSupport.class);

    private final BiConsumer<String, State> stateUpdater;
    private final ThingStatusUpdater statusUpdater;
    private final PointTAccessProvider accessProvider;
    private final String gatewayId;
    private final List<ChannelResourceBinding> bindings;
    private final Map<String, ChannelResourceBinding> bindingsByChannelId;

    /**
     * ADR-011: delays (seconds) after a write at which the bound resources are read back. The first
     * one shows the outcome quickly, the second catches heat pumps that apply a change slowly
     * (observed ~10 s for a DHW charge deactivation).
     */
    private static final List<Long> POLL_AFTER_WRITE_DELAYS_SECONDS = List.of(2L, 10L);

    /**
     * ADR-014: how many consecutive poll cycles a resource that is not declared as optionally absent
     * may answer HTTP 404 before it is treated as unsupported by this gateway and dropped from the
     * loop. One 404 is not enough evidence: the 2026-10-09 capture contains a five-minute HTTP 504
     * storm from the same cloud endpoint, so a single flaky answer must not disable a working channel
     * until the next Thing initialization.
     */
    private static final int ABSENT_CYCLES_BEFORE_UNSUPPORTED = 3;

    /**
     * ADR-015: how many consecutive poll cycles a resource may answer HTTP 403 ({@code "User is
     * unauthorized to access this resource"}) before it is treated as unsupported by this gateway and
     * dropped from the loop. A 403 is as definitive as a 404 for a poll loop: retrying it every cycle
     * cannot succeed, because the account's permission does not change between cycles - only a
     * re-authorization or a different account would. The threshold matches
     * {@link #ABSENT_CYCLES_BEFORE_UNSUPPORTED} so a single flaky answer cannot disable a channel.
     */
    private static final int FORBIDDEN_CYCLES_BEFORE_UNSUPPORTED = 3;

    private @Nullable ScheduledFuture<?> pollingFuture;
    private @Nullable ScheduledExecutorService scheduler;

    /**
     * Channels whose resource this gateway does not offer (ADR-014). Read from
     * {@link #handleCommand} as well as from {@link #poll()}, hence a concurrent set.
     */
    private final Set<String> unsupportedChannelIds = ConcurrentHashMap.newKeySet();

    /**
     * Consecutive HTTP 404 answers per channel for resources that are not declared as optionally
     * absent (ADR-014). Only touched from the {@code synchronized} {@link #poll()}.
     */
    private final Map<String, Integer> consecutiveAbsentCycles = new HashMap<>();

    /**
     * Consecutive HTTP 403 answers per channel (ADR-015). Kept separate from
     * {@link #consecutiveAbsentCycles} so the two counters cannot dilute each other: a resource that
     * alternates between 403 and 404 is still the same unreachable resource three cycles later.
     * Only touched from the {@code synchronized} {@link #poll()}.
     */
    private final Map<String, Integer> consecutiveForbiddenCycles = new HashMap<>();

    public ResourcePollingSupport(BiConsumer<String, State> stateUpdater, ThingStatusUpdater statusUpdater,
            PointTAccessProvider accessProvider, String gatewayId, List<ChannelResourceBinding> bindings) {
        this.stateUpdater = stateUpdater;
        this.statusUpdater = statusUpdater;
        this.accessProvider = accessProvider;
        this.gatewayId = gatewayId;
        this.bindings = List.copyOf(bindings);

        Map<String, ChannelResourceBinding> byChannelId = new HashMap<>();
        for (ChannelResourceBinding binding : this.bindings) {
            byChannelId.put(binding.channelId(), binding);
        }
        this.bindingsByChannelId = Map.copyOf(byChannelId);
    }

    /**
     * Starts polling on the given scheduler, cancelling any previously started polling first.
     * Mirrors the {@code scheduler.scheduleWithFixedDelay(this::poll, 0, refreshInterval,
     * TimeUnit.SECONDS)} call every handler made individually before ADR-006.
     */
    public void start(ScheduledExecutorService scheduler, int refreshIntervalSeconds) {
        stop();
        this.scheduler = scheduler;
        logger.debug("Starting polling of gateway {} every {} s for {} bindings: {}", gatewayId, refreshIntervalSeconds,
                bindings.size(), bindings.stream().map(ChannelResourceBinding::resourcePath).toList());
        pollingFuture = scheduler.scheduleWithFixedDelay(this::poll, 0, refreshIntervalSeconds, TimeUnit.SECONDS);
    }

    /** Cancels polling. Call from the handler's own {@code dispose()}. */
    public void stop() {
        ScheduledFuture<?> future = pollingFuture;
        if (future != null) {
            future.cancel(true);
        }
        pollingFuture = null;
        scheduler = null;
    }

    /**
     * Reads every bound resource and updates the corresponding channel state. Public so a handler
     * can also trigger an immediate out-of-cycle poll (e.g. {@code scheduler.execute(this::poll)}
     * from a {@code RefreshType} command), exactly as {@code GatewayHandler} did before ADR-006.
     *
     * <p>
     * Each binding's resource fetch is isolated from the others (ADR-006, "Poll-cycle resilience"
     * decision): a {@link PointTApiException} on one resource sets only that resource's channel to
     * {@link UnDefType#UNDEF} and the loop continues with the remaining bindings, instead of
     * aborting the whole cycle. The Thing goes {@code ONLINE} if at least one binding got a response
     * from the gateway in the cycle, and only goes {@code OFFLINE}/{@code COMMUNICATION_ERROR} if
     * every binding failed. This mirrors the reference implementation's
     * {@code BuderusDataUpdateCoordinator}, which fetches each resource in its own try/except and only
     * fails the whole update once none of them could be fetched.
     *
     * <p>
     * ADR-014: the fetch goes through {@link ResourceApi#tryGetResource}, so an HTTP 404 is the
     * gateway's definitive "this resource does not exist here" instead of a failure. Such a resource
     * reports {@link UnDefType#UNDEF}, contributes no failure message and counts as a response for the
     * Thing status. A binding can declare via {@link ChannelResourceBinding#asOptional()} that its
     * resource legitimately disappears between cycles (a remaining-time resource that only exists while
     * its process runs) - that channel keeps being polled after a 404. A resource that is not optional
     * and answers 404 in {@link #ABSENT_CYCLES_BEFORE_UNSUPPORTED} consecutive cycles is treated as
     * unsupported by this gateway: it is dropped from the loop and its channel stays {@code UNDEF}.
     *
     * <p>
     * ADR-014: the payload of a fetched resource is resolved as {@code value} -> {@code references} ->
     * {@code values}, because list resources use either of the two list-carrying fields depending on
     * the gateway.
     *
     * <p>
     * ADR-015 "HTTP 403 Is a Definitive Resource Answer, Like HTTP 404": a 403 is handled the same way
     * as a 404 - the channel reports {@code UNDEF}, the answer counts as a response for the Thing status
     * and the resource is dropped from the loop after {@link #FORBIDDEN_CYCLES_BEFORE_UNSUPPORTED}
     * consecutive cycles. It differs from a 404 only in that the threshold also applies to resources
     * declared as optionally absent, since a permission gap is not a resource that comes and goes.
     *
     * <p>
     * ADR-009 "HTTP 401 vs. 403 Classification": a {@link PointTAuthException} (HTTP 401) gets the
     * exact same per-binding isolation - it no longer aborts the remaining bindings either. It
     * still invalidates the access token (a 401 means the token really is dead), but the loop keeps
     * going, exactly like a plain {@link PointTApiException} does. This replaces the old behavior
     * where any access-token rejection aborted the whole cycle immediately - correct for a token
     * that really was dead, but wrong for the live incident (2026-08-15) that motivated ADR-009: an
     * HTTP 403 on one resource turned out to be a permission gap specific to that resource, not a
     * dead token, yet it aborted the other two bound resources on that Thing unnecessarily. HTTP
     * 403 is no longer classified as {@link PointTAuthException} at all as of ADR-009 - see
     * {@link ResourceApi#getResource} - so it already falls into the plain
     * {@link PointTApiException} branch below without any special-casing here.
     *
     * <p>
     * {@code @SuppressWarnings("null")}: {@code binding.stateReader().apply(...)} triggers an
     * "unsafe interpretation of method return type as @NonNull" compiler info - {@code
     * java.util.function.Function} is not designed with null type annotations in mind, so this is
     * noise, not a real null-safety issue (same rationale as the Mockito test classes, see
     * {@code rules/testing-rules.md}).
     *
     * <p>
     * ADR-008 "Type-Aware Resource State Mapping": each fetched {@link ResourceDto} carries not
     * just its raw {@code value} but the gateway's own declared {@code type} for it (e.g.
     * {@code "stringValue"}, {@code "floatValue"}) - both are wrapped into one {@link ResourceValue}
     * and handed to {@code binding.stateReader()}, so a reader like {@link StateMappers#onOff} can
     * branch on the declared type instead of guessing from the value's JSON shape.
     */
    @SuppressWarnings("null")
    public synchronized void poll() {
        String accessToken;
        ResourceApi apiClient;
        try {
            accessToken = accessProvider.getValidAccessToken();
            apiClient = accessProvider.getApiClient();
        } catch (PointTAuthException e) {
            accessProvider.invalidateAccessToken();
            logger.debug("Access token rejected during poll: {}", e.getMessage());
            statusUpdater.updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            return;
        } catch (PointTApiException e) {
            logger.debug("Poll aborted, could not obtain access token or API client: {}", e.getMessage());
            statusUpdater.updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            return;
        }

        int responded = 0;
        @Nullable
        String lastFailureMessage = null;
        for (ChannelResourceBinding binding : bindings) {
            if (unsupportedChannelIds.contains(binding.channelId())) {
                continue;
            }
            try {
                Optional<ResourceDto> fetched = apiClient.tryGetResource(accessToken, gatewayId,
                        binding.resourcePath());
                if (fetched.isEmpty()) {
                    // ADR-014: HTTP 404 is the gateway's definitive answer that this resource does not
                    // exist here - not a failure. ResourceApi.tryGetResource() already logged the
                    // path at DEBUG.
                    responded++;
                    handleAbsentResource(binding);
                    continue;
                }
                ResourceDto resource = fetched.get();
                JsonElement value = effectiveValue(resource);
                String type = resource.type;
                String unit = resource.unitOfMeasure;
                consecutiveAbsentCycles.remove(binding.channelId());
                consecutiveForbiddenCycles.remove(binding.channelId());
                State newState;
                if (value == null) {
                    // Diagnostics: the gateway answered successfully but the envelope carries no
                    // payload at all - ResourceApi.getResource() already logged the raw body at
                    // DEBUG.
                    logger.debug(
                            "Resource {} (channel {}) answered without a value (type='{}', writeable={}), "
                                    + "reporting NULL",
                            binding.resourcePath(), binding.channelId(), type, resource.writeable);
                    newState = UnDefType.NULL;
                } else {
                    newState = binding.stateReader()
                            .apply(new ResourceValue(type == null ? "" : type, unit == null ? "" : unit, value));
                }
                logger.trace("Poll {}: channel={} type={} unit={} value={} -> state={}", binding.resourcePath(),
                        binding.channelId(), type, unit, value, newState);
                stateUpdater.accept(binding.channelId(), newState);
                responded++;
            } catch (PointTAuthException e) {
                // ADR-009: HTTP 401 (the only status that reaches PointTAuthException at all - see
                // the shared HTTP send path in the cloud client) still invalidates the token, but no
                // longer aborts the remaining bindings in this cycle; isolated exactly like the
                // PointTApiException branch below.
                accessProvider.invalidateAccessToken();
                logger.debug("Access token rejected for {}, will retry after refresh: {}", binding.resourcePath(),
                        e.getMessage());
                stateUpdater.accept(binding.channelId(), UnDefType.UNDEF);
                lastFailureMessage = e.getMessage();
            } catch (PointTApiException e) {
                if (e.getHttpStatus() == HttpStatus.FORBIDDEN_403) {
                    // ADR-015: a 403 is as definitive as a 404 - the account is not permitted to read
                    // this resource, and no number of retries changes that. Before ADR-015 this fell
                    // through to the generic failure branch below, so a denied resource was fetched
                    // and logged again in every single cycle for the lifetime of the Thing.
                    handleForbiddenResource(binding);
                    continue;
                }
                logger.debug("Poll failed for {}: {}", binding.resourcePath(), e.getMessage());
                stateUpdater.accept(binding.channelId(), UnDefType.UNDEF);
                lastFailureMessage = e.getMessage();
            } catch (RuntimeException e) {
                // TODO ($Release): remove this catch once every stateReader() in every handler's
                // bindings is confirmed to only ever throw PointTApiException/PointTAuthException.
                // Interim safety net after the dhwCircuits/{id}/charge incident (2026-08-15): a
                // bug in a single binding's stateReader() - e.g. StateMappers.onOff() calling
                // value.getAsInt() on a String - threw an uncaught NumberFormatException here,
                // which escaped poll() entirely, killed the scheduled task, and left the Thing
                // stuck at UNKNOWN forever because ONLINE is only reported after the loop
                // finishes. This directly contradicts the ADR-006 "Poll-cycle resilience"
                // guarantee documented above (one binding failing must not abort the cycle), so
                // this must go back to being an unhandled bug surface once every mapper is
                // verified robust - swallowing arbitrary RuntimeExceptions here permanently would
                // hide real defects instead of fixing them.
                logger.warn("Unexpected error mapping resource {} for channel {}, marking UNDEF: {}",
                        binding.resourcePath(), binding.channelId(), e.getMessage());
                stateUpdater.accept(binding.channelId(), UnDefType.UNDEF);
                lastFailureMessage = e.getMessage();
            }
        }

        logger.debug("Poll cycle for gateway {} finished: {}/{} bindings got a response ({} channels unsupported)",
                gatewayId, responded, bindings.size(), unsupportedChannelIds.size());
        if (responded > 0) {
            statusUpdater.updateStatus(ThingStatus.ONLINE, ThingStatusDetail.NONE, null);
        } else {
            statusUpdater.updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, lastFailureMessage);
        }
    }

    /**
     * ADR-014: resolves the payload of a fetched resource - {@code value} for scalar resources,
     * {@code references} or {@code values} for list resources, depending on the gateway.
     *
     * @return the payload to hand to the binding's reader, or {@code null} if the envelope carries none
     */
    private static @Nullable JsonElement effectiveValue(ResourceDto resource) {
        if (resource.value != null) {
            return resource.value;
        }
        if (resource.references != null) {
            return resource.references;
        }
        return resource.values;
    }

    /**
     * ADR-014: handles a resource the gateway answered HTTP 404 for - see {@link #poll()} for the
     * rules. Reports {@code UNDEF} and either keeps polling the resource (declared as optionally
     * absent) or counts the absence until the resource is dropped as unsupported.
     */
    private void handleAbsentResource(ChannelResourceBinding binding) {
        stateUpdater.accept(binding.channelId(), UnDefType.UNDEF);
        if (binding.optional()) {
            logger.trace("Resource {} (channel {}) is not present in this cycle, reporting UNDEF",
                    binding.resourcePath(), binding.channelId());
            return;
        }

        Integer previousCycles = consecutiveAbsentCycles.get(binding.channelId());
        int absentCycles = (previousCycles == null ? 0 : previousCycles) + 1;
        if (absentCycles >= ABSENT_CYCLES_BEFORE_UNSUPPORTED) {
            unsupportedChannelIds.add(binding.channelId());
            consecutiveAbsentCycles.remove(binding.channelId());
            logger.info(
                    "Resource {} (channel {}) answered HTTP 404 in {} consecutive poll cycles; this gateway does "
                            + "not offer it, so it will no longer be polled",
                    binding.resourcePath(), binding.channelId(), absentCycles);
        } else {
            consecutiveAbsentCycles.put(binding.channelId(), absentCycles);
            logger.debug(
                    "Resource {} (channel {}) is not present (404 in {} of {} cycles before it is considered "
                            + "unsupported)",
                    binding.resourcePath(), binding.channelId(), absentCycles, ABSENT_CYCLES_BEFORE_UNSUPPORTED);
        }
    }

    /**
     * ADR-015: handles a resource the gateway answered HTTP 403 for - it exists (or is not reachable at
     * all), but this account is not permitted to read it. Reports {@code UNDEF}, counts as "the gateway
     * responded" for the Thing status (a permission gap is not a communication failure), and drops the
     * resource from the loop once the 403 is confirmed across {@link
     * #FORBIDDEN_CYCLES_BEFORE_UNSUPPORTED} consecutive cycles.
     *
     * <p>
     * Unlike {@link #handleAbsentResource} this counts for optional resources too: "this resource is
     * momentarily not there" (the optional case, e.g. a remaining time that only exists while its
     * process runs) and "this account may not read this resource" are different conditions, and only
     * the first one justifies an unbounded retry.
     */
    private void handleForbiddenResource(ChannelResourceBinding binding) {
        stateUpdater.accept(binding.channelId(), UnDefType.UNDEF);

        Integer previousCycles = consecutiveForbiddenCycles.get(binding.channelId());
        int forbiddenCycles = (previousCycles == null ? 0 : previousCycles) + 1;
        if (forbiddenCycles >= FORBIDDEN_CYCLES_BEFORE_UNSUPPORTED) {
            unsupportedChannelIds.add(binding.channelId());
            consecutiveForbiddenCycles.remove(binding.channelId());
            logger.info(
                    "Resource {} (channel {}) answered HTTP 403 in {} consecutive poll cycles; this account is not "
                            + "permitted to read it, so it will no longer be polled",
                    binding.resourcePath(), binding.channelId(), forbiddenCycles);
        } else {
            consecutiveForbiddenCycles.put(binding.channelId(), forbiddenCycles);
            logger.debug(
                    "Resource {} (channel {}) is not permitted for this account (403 in {} of {} cycles before it is "
                            + "considered unsupported)",
                    binding.resourcePath(), binding.channelId(), forbiddenCycles, FORBIDDEN_CYCLES_BEFORE_UNSUPPORTED);
        }
    }

    /**
     * Writes a command to its bound resource, if the channel is known and writable. Call from the
     * handler's own {@code handleCommand(ChannelUID, Command)} for anything that is not a
     * {@code RefreshType} (handlers keep handling {@code RefreshType} themselves, since that maps
     * to {@link #poll()}, not a write).
     *
     * <p>
     * {@code @SuppressWarnings("null")}: {@code writer.apply(command)} triggers the same
     * "unsafe interpretation of method return type as @NonNull" compiler info as {@link #poll()}
     * above, for the same reason - {@code java.util.function.Function} is not null-annotated.
     */
    @SuppressWarnings("null")
    public void handleCommand(String channelId, Command command) {
        ChannelResourceBinding binding = bindingsByChannelId.get(channelId);
        if (binding == null) {
            logger.debug("Ignoring command {} for unknown channel {}", command, channelId);
            return;
        }
        if (unsupportedChannelIds.contains(channelId)) {
            // ADR-014: the gateway answered HTTP 404 for this resource in several consecutive poll
            // cycles, so a write would only produce another 404 warning.
            logger.debug("Ignoring command {} for channel {} - this gateway does not offer its resource {}", command,
                    channelId, binding.resourcePath());
            return;
        }

        Function<Command, JsonElement> writer = binding.commandWriter();
        if (writer == null) {
            logger.debug("Ignoring command {} for read-only channel {}", command, channelId);
            return;
        }

        JsonElement jsonValue;
        try {
            jsonValue = writer.apply(command);
        } catch (IllegalArgumentException e) {
            logger.warn("Cannot map command {} for channel {}: {}", command, channelId, e.getMessage());
            return;
        }

        logger.debug("Command {} for channel {} -> PUT {} value={}", command, channelId, binding.resourcePath(),
                jsonValue);
        try {
            String accessToken = accessProvider.getValidAccessToken();
            accessProvider.getApiClient().putResource(accessToken, gatewayId, binding.resourcePath(), jsonValue);
            logger.debug("Write of {} to {} accepted by the gateway, reading back after {} s", jsonValue,
                    binding.resourcePath(), POLL_AFTER_WRITE_DELAYS_SECONDS);
        } catch (PointTAuthException e) {
            // ADR-011: a failed write no longer pushes the Thing OFFLINE - the regular poll owns the
            // Thing status exclusively. The token is still invalidated since a 401 means it is dead.
            accessProvider.invalidateAccessToken();
            logger.warn("Access token rejected while writing {} to {}: {}", jsonValue, binding.resourcePath(),
                    e.getMessage());
        } catch (PointTApiException e) {
            logger.warn("Could not write {} to resource {} (HTTP {}): {}", jsonValue, binding.resourcePath(),
                    e.getHttpStatus(), e.getMessage());
        }

        // ADR-011: always read back afterwards, also after a failed write - so the Item reflects what
        // the gateway really holds instead of keeping the optimistic command state until the next
        // regular poll.
        schedulePollAfterWrite();
    }

    private void schedulePollAfterWrite() {
        ScheduledExecutorService currentScheduler = scheduler;
        if (currentScheduler == null) {
            logger.debug("No scheduler available (polling not started) - skipping read-back after write");
            return;
        }
        for (Long delay : POLL_AFTER_WRITE_DELAYS_SECONDS) {
            currentScheduler.schedule(this::poll, delay, TimeUnit.SECONDS);
        }
    }
}
