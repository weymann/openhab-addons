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

import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_DHW_CHARGE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_DHW_CHARGE_DURATION;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_DHW_CHARGE_REMAINING_TIME;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_DHW_OPERATION_MODE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_DHW_REDUCE_TEMP_ON_ALARM;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_DHW_SINGLE_CHARGE_SETPOINT;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HC_BOOST_DURATION;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HC_BOOST_MODE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HC_BOOST_REMAINING_TIME;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HC_BOOST_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HC_MANUAL_ROOM_SETPOINT;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HEAT_SOURCE_ACTUAL_SUPPLY_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HEAT_SOURCE_CH_STATUS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HEAT_SOURCE_COMPRESSOR_STATUS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HEAT_SOURCE_NUMBER_OF_STARTS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HEAT_SOURCE_RETURN_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_HEAT_SOURCE_WORKING_TIME_TOTAL_SYSTEM;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.BOOST_DURATION_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.BOOST_MODE_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.BOOST_REMAINING_TIME_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.BOOST_TEMPERATURE_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_CHARGE_DURATION_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_CHARGE_REMAINING_TIME_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_CHARGE_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_CIRCUITS_LIST;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_OPERATION_MODE_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_REDUCE_TEMP_ON_ALARM_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.DHW_SINGLE_CHARGE_SETPOINT_TEMPLATE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEATING_CIRCUITS_LIST;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_ACTUAL_SUPPLY_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_CH_STATUS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_COMPRESSOR_STATUS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_ID_DEFAULT;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_NUMBER_OF_STARTS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_RETURN_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_STATUS_PROBE_CANDIDATES;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_WORKING_TIME_TOTAL_SYSTEM;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.MANUAL_ROOM_SETPOINT_TEMPLATE;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.api.PointTAuthException;
import org.openhab.binding.boschthermotechnology.internal.config.SubThingConfiguration;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ChannelResourceBinding;
import org.openhab.binding.boschthermotechnology.internal.handler.support.CommandWriters;
import org.openhab.binding.boschthermotechnology.internal.handler.support.OptionMapping;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ResourcePollingSupport;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ResourceValue;
import org.openhab.binding.boschthermotechnology.internal.handler.support.StateMappers;
import org.openhab.core.library.unit.Units;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.Channel;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.thing.binding.builder.ChannelBuilder;
import org.openhab.core.thing.type.ChannelTypeUID;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.openhab.core.types.State;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;

/**
 * The {@link HeatpumpHandler} represents the heating circuits, DHW circuits, and heat source(s)
 * of one gateway - the functional core of what the old, monolithic {@code gateway} Thing used to
 * be before ADR-005/ADR-006.
 *
 * <p>
 * Unlike every other child thing-type, its channel groups are not static: {@code initialize()}
 * reads {@code resource/heatingCircuits} and {@code resource/dhwCircuits} to discover how many
 * circuits this gateway actually has, and builds one {@code heating-circuit-{circuitId}}/
 * {@code dhw-circuit-{circuitId}} channel group per discovered circuit id (e.g.
 * {@code heating-circuit-hc1}), generalizing the single hardcoded {@code hc1}/{@code dhw1} channels
 * this binding exposed before ADR-006. Group names are keyed by the circuit's own id, not its
 * position in the API's response list - see the {@code $QA} comment in
 * {@code discoverCircuitsAndStartPolling} for why. The single {@code heat-source-1} group is always
 * added using the flat, non-circuit-id heat-source paths - see
 * {@link org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths}
 * for why heat sources are not templated the same way yet.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class HeatpumpHandler extends BaseThingHandler {

    private static final String BINDING_ID = "boschthermotechnology";
    private static final String GROUP_HEATING_CIRCUIT_PREFIX = "heating-circuit-";
    private static final String GROUP_DHW_CIRCUIT_PREFIX = "dhw-circuit-";
    private static final String GROUP_HEAT_SOURCE_PREFIX = "heat-source-";

    /**
     * ADR-011: {@code dhwCircuits/{id}/charge} is a {@code "stringValue"} resource that reports and
     * expects {@code "start"}/{@code "stop"} - writing a JSON boolean is silently ignored by the
     * heat pump (reported 2026-10-06: the Item snapped back to OFF on the next poll).
     */
    private static final String DHW_CHARGE_ON_TOKEN = "start";
    private static final String DHW_CHARGE_OFF_TOKEN = "stop";

    /** ADR-011: {@code dhwCircuits/{id}/reduceTempOnAlarm} uses {@code "on"}/{@code "off"} Strings. */
    private static final String ON_OFF_ON_TOKEN = "on";
    private static final String ON_OFF_OFF_TOKEN = "off";

    /**
     * Mapping between the {@code dhw-operation-mode} channel's Number codes (see the {@code option}
     * values in {@code thing-types.xml}) and the wire values the gateway reports: observed live
     * (2026-10-08) {@code allowedValues} are {@code ["Off","low","high","ownprogram","eco"]}. Reading is
     * case-insensitive, writing reuses the spelling last reported (see {@link OptionMapping}).
     */
    private final OptionMapping dhwOperationMode = OptionMapping.ofWireValues("dhw-operation-mode", "Off", "low",
            "high", "ownprogram", "eco");

    /**
     * Mapping between the {@code compressor-status} channel's Number codes (see the {@code option}
     * values in {@code thing-types.xml}) and the wire values the vendor app declares in its
     * {@code CompressorStatus} enum ({@code @SerializedName} order: off, heating, cooling, dhw, pool,
     * pool_heat, defrost, alarm). The app reads the same resource - {@code /heatSources/compressor/status}
     * - for the "My Heat Pump" overview, which is why this channel replaces the boiler-oriented
     * {@code ch-status} on a heat pump (ADR-014). Read-only, so there is no writer counterpart.
     */
    private final OptionMapping compressorStatus = OptionMapping.ofWireValues("compressor-status", "off", "heating",
            "cooling", "dhw", "pool", "pool_heat", "defrost", "alarm");

    private final Logger logger = LoggerFactory.getLogger(HeatpumpHandler.class);

    private @Nullable ResourcePollingSupport pollingSupport;
    private @Nullable ScheduledFuture<?> discoveryFuture;

    public HeatpumpHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        SubThingConfiguration config = getConfigAs(SubThingConfiguration.class);
        if (config.gatewayId.isBlank()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.CONFIGURATION_ERROR, "gatewayId must not be empty");
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);
        // ADR-006 "Heatpump circuit discovery resilience": retried on config.refreshInterval
        // instead of a one-shot submit() - a transient failure here must not leave this Thing
        // permanently OFFLINE with no channels and nothing left to retry it. See the no-op guard
        // at the top of discoverCircuitsAndStartPolling() for what stops this from repeating
        // forever once discovery has actually succeeded.
        discoveryFuture = scheduler.scheduleWithFixedDelay(() -> discoverCircuitsAndStartPolling(config), 0,
                config.refreshInterval, TimeUnit.SECONDS);
    }

    /**
     * Reads the circuit lists to build this thing's dynamic channel groups, then starts regular
     * polling. Runs on the handler's own scheduler (not the openHAB event thread) since it makes
     * blocking HTTP calls, exactly like the regular poll cycle does.
     *
     * <p>
     * ADR-006 "Heatpump circuit discovery resilience": scheduled repeatedly on
     * {@code config.refreshInterval} (see {@link #initialize()}) instead of run once, so a failed
     * attempt is retried automatically instead of leaving this Thing permanently {@code OFFLINE}
     * with no channels. Once discovery has succeeded and {@link #pollingSupport} is set, every
     * further scheduled invocation is a no-op - it must not rebuild channels (and silently unlink
     * the user's existing Items) on every subsequent cycle.
     */
    private void discoverCircuitsAndStartPolling(SubThingConfiguration config) {
        if (pollingSupport != null) {
            return;
        }

        GatewayHandler gatewayHandler = getGatewayHandler();
        if (gatewayHandler == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.BRIDGE_UNINITIALIZED);
            return;
        }

        String accessToken;
        PointTApiClient apiClient;
        try {
            accessToken = gatewayHandler.getValidAccessToken();
            apiClient = gatewayHandler.getApiClient();
        } catch (PointTAuthException e) {
            gatewayHandler.invalidateAccessToken();
            logger.debug("Access token rejected while discovering circuits: {}", e.getMessage());
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            return;
        } catch (PointTApiException e) {
            logger.debug("Could not obtain access token or API client, will retry: {}", e.getMessage());
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, e.getMessage());
            return;
        }

        // The two list calls are isolated from each other (ADR-006 "Heatpump circuit discovery
        // resilience"): a failure on one must not prevent the other from being attempted in the
        // same cycle. Unlike the regular poll loop, though, we only proceed past both calls if
        // *neither* failed - see the $QA reasoning below about not touching channels on a partial
        // result.
        List<String> heatingCircuitIds = List.of();
        List<String> dhwCircuitIds = List.of();
        boolean discoveryFailed = false;
        @Nullable
        String lastFailureMessage = null;

        try {
            heatingCircuitIds = apiClient.listResourceIds(accessToken, config.gatewayId, HEATING_CIRCUITS_LIST);
        } catch (PointTAuthException e) {
            // ADR-009: an access-token rejection (HTTP 401) no longer aborts this discovery attempt
            // immediately - the dhwCircuits call below is still attempted, isolated exactly like a
            // plain PointTApiException already was (ADR-006 "Heatpump circuit discovery resilience").
            gatewayHandler.invalidateAccessToken();
            logger.debug("Access token rejected while discovering heating circuits, will still attempt DHW "
                    + "circuits: {}", e.getMessage());
            discoveryFailed = true;
            lastFailureMessage = e.getMessage();
        } catch (PointTApiException e) {
            logger.debug("Could not discover heating circuits for gateway {}, will retry: {}", config.gatewayId,
                    e.getMessage());
            discoveryFailed = true;
            lastFailureMessage = e.getMessage();
        }

        try {
            dhwCircuitIds = apiClient.listResourceIds(accessToken, config.gatewayId, DHW_CIRCUITS_LIST);
        } catch (PointTAuthException e) {
            gatewayHandler.invalidateAccessToken();
            logger.debug("Access token rejected while discovering DHW circuits: {}", e.getMessage());
            discoveryFailed = true;
            lastFailureMessage = e.getMessage();
        } catch (PointTApiException e) {
            logger.debug("Could not discover DHW circuits for gateway {}, will retry: {}", config.gatewayId,
                    e.getMessage());
            discoveryFailed = true;
            lastFailureMessage = e.getMessage();
        }

        logger.debug("Heatpump discovery for gateway {}: heatingCircuits={}, dhwCircuits={}, failed={}",
                config.gatewayId, heatingCircuitIds, dhwCircuitIds, discoveryFailed);

        if (discoveryFailed) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR, lastFailureMessage);
            return;
        }

        // $QA: both lists empty is treated as a discovery failure, not "zero circuits" - bail
        // out *before* touching this thing's channels. Rebuilding with an empty/near-empty
        // channel list here would silently unlink every Item the user already has on a working
        // thing if a transient API hiccup returned no circuits on a later re-initialize().
        if (heatingCircuitIds.isEmpty() && dhwCircuitIds.isEmpty()) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.COMMUNICATION_ERROR,
                    "No heating or DHW circuits were reported for gateway " + config.gatewayId);
            return;
        }

        List<Channel> channels = new ArrayList<>();
        List<ChannelResourceBinding> bindings = new ArrayList<>();

        // $QA: group id is derived from the circuit's own id (e.g. "heating-circuit-hc1"), not
        // its position in the list. The PointT API gives no ordering guarantee between calls -
        // indexing by position would silently remap an existing Item link onto a different
        // physical circuit if the API ever returned the list in a different order (e.g. after a
        // gateway firmware update or an openHAB restart).
        for (String circuitId : heatingCircuitIds) {
            addHeatingCircuit(channels, bindings, GROUP_HEATING_CIRCUIT_PREFIX + circuitId, circuitId);
        }

        for (String circuitId : dhwCircuitIds) {
            addDhwCircuit(channels, bindings, GROUP_DHW_CIRCUIT_PREFIX + circuitId, circuitId);
        }

        addHeatSource(channels, bindings, GROUP_HEAT_SOURCE_PREFIX + HEAT_SOURCE_ID_DEFAULT);

        logger.debug("Heatpump gateway {}: built {} channels, {} resource bindings ({})", config.gatewayId,
                channels.size(), bindings.size(), bindings.stream().map(ChannelResourceBinding::resourcePath).toList());
        updateThing(editThing().withChannels(channels).build());

        ResourcePollingSupport support = new ResourcePollingSupport(this::updateState, this::updateStatus,
                gatewayHandler, config.gatewayId, bindings);
        pollingSupport = support;
        support.start(scheduler, config.refreshInterval);

        probeHeatSourceStatusCandidates(apiClient, accessToken, config.gatewayId);
    }

    /**
     * Diagnostic, once per Thing start: some gateways (a K40 heat pump, 2026-10-09) answer HTTP 404 for
     * {@code heatSources/chStatus}, so {@code ch-status} stays {@code UNDEF}. To find the resource that
     * reports the central-heating status there, every candidate in
     * {@link org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths#HEAT_SOURCE_STATUS_PROBE_CANDIDATES}
     * is read once and logged at {@code INFO} with its HTTP outcome, type, unit and value. Never throws and
     * never touches channels or the Thing status - a failure here is only logged.
     */
    private void probeHeatSourceStatusCandidates(PointTApiClient apiClient, String accessToken, String gatewayId) {
        for (String path : HEAT_SOURCE_STATUS_PROBE_CANDIDATES) {
            try {
                var resource = apiClient.tryGetResource(accessToken, gatewayId, path);
                if (resource.isPresent()) {
                    var r = resource.get();
                    logger.info("Heat-source probe {}: present, type={}, unit={}, value={}", path, r.type,
                            r.unitOfMeasure,
                            r.value != null ? r.value : r.references != null ? r.references : r.values);
                } else {
                    logger.info("Heat-source probe {}: absent (HTTP 404)", path);
                }
            } catch (PointTApiException e) {
                // PointTAuthException is a PointTApiException; a rejected token is simply retried by the poll loop.
                logger.info("Heat-source probe {}: failed with HTTP {}: {}", path, e.getHttpStatus(), e.getMessage());
            }
        }
    }

    private void addHeatingCircuit(List<Channel> channels, List<ChannelResourceBinding> bindings, String groupId,
            String circuitId) {
        addChannel(channels, groupId, CHANNEL_HC_MANUAL_ROOM_SETPOINT, "Number:Temperature", "manual-room-setpoint");
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_HC_MANUAL_ROOM_SETPOINT),
                MANUAL_ROOM_SETPOINT_TEMPLATE.formatted(circuitId), StateMappers::temperature, CommandWriters::number));

        // Heating boost (the vendor app's "Boost" button): boostMode is an "on"/"off" String resource like
        // awayMode; duration and temperature are numeric and writable, remaining time is read-only. Boost
        // duration, boost remaining time and the total working time publish time quantities converted from
        // the unit the gateway declares for them ("hours", "mins" and "s" on the captured gateway), see
        // ADR-014.
        //
        // $QA: boostRemainingTime only exists while the boost runs - it answers HTTP 404 while the boost is
        // off (observed 2026-10-09, in the same capture in which boostTemperature answered 404 during a
        // running boost). It is therefore marked as optionally absent, so its 404 reports UNDEF for that
        // cycle without counting towards the "resource not supported" threshold (ADR-014). boostTemperature
        // is deliberately left non-optional: this gateway never offered it, so after three cycles it stops
        // being polled instead of wasting a request per cycle forever.
        addChannel(channels, groupId, CHANNEL_HC_BOOST_MODE, "Switch", "heating-boost-mode");
        addChannel(channels, groupId, CHANNEL_HC_BOOST_DURATION, "Number:Time", "heating-boost-duration");
        addChannel(channels, groupId, CHANNEL_HC_BOOST_TEMPERATURE, "Number:Temperature", "heating-boost-temperature");
        addChannel(channels, groupId, CHANNEL_HC_BOOST_REMAINING_TIME, "Number:Time", "heating-boost-remaining-time");
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_HC_BOOST_MODE),
                BOOST_MODE_TEMPLATE.formatted(circuitId), StateMappers::onOff,
                CommandWriters.onOffTokens(ON_OFF_ON_TOKEN, ON_OFF_OFF_TOKEN)));
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_HC_BOOST_DURATION),
                BOOST_DURATION_TEMPLATE.formatted(circuitId), StateMappers.durationAs(Units.HOUR),
                CommandWriters.numberIn(Units.HOUR)));
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_HC_BOOST_TEMPERATURE),
                BOOST_TEMPERATURE_TEMPLATE.formatted(circuitId), StateMappers::temperature, CommandWriters::number));
        bindings.add(ChannelResourceBinding
                .readOnly(groupChannelId(groupId, CHANNEL_HC_BOOST_REMAINING_TIME),
                        BOOST_REMAINING_TIME_TEMPLATE.formatted(circuitId), StateMappers.durationAs(Units.MINUTE))
                .asOptional());
    }

    private void addDhwCircuit(List<Channel> channels, List<ChannelResourceBinding> bindings, String groupId,
            String circuitId) {
        addChannel(channels, groupId, CHANNEL_DHW_CHARGE_DURATION, "Number:Time", "dhw-charge-duration");
        addChannel(channels, groupId, CHANNEL_DHW_CHARGE_REMAINING_TIME, "Number:Time", "dhw-charge-remaining-time");
        addChannel(channels, groupId, CHANNEL_DHW_SINGLE_CHARGE_SETPOINT, "Number:Temperature",
                "dhw-single-charge-setpoint");
        addChannel(channels, groupId, CHANNEL_DHW_OPERATION_MODE, "Number", "dhw-operation-mode");
        addChannel(channels, groupId, CHANNEL_DHW_CHARGE, "Switch", "dhw-charge");
        addChannel(channels, groupId, CHANNEL_DHW_REDUCE_TEMP_ON_ALARM, "Switch", "dhw-reduce-temp-on-alarm");

        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_DHW_CHARGE_DURATION),
                DHW_CHARGE_DURATION_TEMPLATE.formatted(circuitId), StateMappers.durationAs(Units.MINUTE),
                CommandWriters.numberIn(Units.MINUTE)));
        // ADR-014: the vendor app reads the remaining time of a running instant charge from
        // dhwCircuits/{id}/chargeRemainingTime (PointtService.getExtraDhwRemainingTime, FloatValue) and
        // tolerates its absence with onErrorReturnItem - like boostRemainingTime, the resource only
        // exists while the charge runs, so it is declared as optionally absent here too.
        bindings.add(ChannelResourceBinding
                .readOnly(groupChannelId(groupId, CHANNEL_DHW_CHARGE_REMAINING_TIME),
                        DHW_CHARGE_REMAINING_TIME_TEMPLATE.formatted(circuitId), StateMappers.durationAs(Units.MINUTE))
                .asOptional());
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_DHW_SINGLE_CHARGE_SETPOINT),
                DHW_SINGLE_CHARGE_SETPOINT_TEMPLATE.formatted(circuitId), StateMappers::temperature,
                CommandWriters::number));
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_DHW_OPERATION_MODE),
                DHW_OPERATION_MODE_TEMPLATE.formatted(circuitId), this::toDhwOperationModeState,
                this::toDhwOperationModeJson));
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_DHW_CHARGE),
                DHW_CHARGE_TEMPLATE.formatted(circuitId), StateMappers::onOff,
                CommandWriters.onOffTokens(DHW_CHARGE_ON_TOKEN, DHW_CHARGE_OFF_TOKEN)));
        bindings.add(ChannelResourceBinding.readWrite(groupChannelId(groupId, CHANNEL_DHW_REDUCE_TEMP_ON_ALARM),
                DHW_REDUCE_TEMP_ON_ALARM_TEMPLATE.formatted(circuitId), StateMappers::onOff,
                CommandWriters.onOffTokens(ON_OFF_ON_TOKEN, ON_OFF_OFF_TOKEN)));
    }

    private void addHeatSource(List<Channel> channels, List<ChannelResourceBinding> bindings, String groupId) {
        addChannel(channels, groupId, CHANNEL_HEAT_SOURCE_CH_STATUS, "Switch", "heat-source-ch-status");
        addChannel(channels, groupId, CHANNEL_HEAT_SOURCE_COMPRESSOR_STATUS, "Number", "heat-source-compressor-status");
        addChannel(channels, groupId, CHANNEL_HEAT_SOURCE_ACTUAL_SUPPLY_TEMPERATURE, "Number:Temperature",
                "heat-source-actual-supply-temperature");
        addChannel(channels, groupId, CHANNEL_HEAT_SOURCE_RETURN_TEMPERATURE, "Number:Temperature",
                "heat-source-return-temperature");
        addChannel(channels, groupId, CHANNEL_HEAT_SOURCE_NUMBER_OF_STARTS, "Number", "heat-source-number-of-starts");
        addChannel(channels, groupId, CHANNEL_HEAT_SOURCE_WORKING_TIME_TOTAL_SYSTEM, "Number:Time",
                "heat-source-working-time-total-system");

        bindings.add(ChannelResourceBinding.readOnly(groupChannelId(groupId, CHANNEL_HEAT_SOURCE_CH_STATUS),
                HEAT_SOURCE_CH_STATUS, StateMappers::activeUnlessOff));
        // ADR-014: the live compressor state the vendor app shows on its "My Heat Pump" overview. Not
        // declared as optionally absent: either this gateway reports the resource or it does not, and in
        // the latter case the ADR-014 absence handling logs it once and stops polling it.
        bindings.add(ChannelResourceBinding.readOnly(groupChannelId(groupId, CHANNEL_HEAT_SOURCE_COMPRESSOR_STATUS),
                HEAT_SOURCE_COMPRESSOR_STATUS, this::toCompressorStatusState));
        bindings.add(
                ChannelResourceBinding.readOnly(groupChannelId(groupId, CHANNEL_HEAT_SOURCE_ACTUAL_SUPPLY_TEMPERATURE),
                        HEAT_SOURCE_ACTUAL_SUPPLY_TEMPERATURE, StateMappers::temperature));
        bindings.add(ChannelResourceBinding.readOnly(groupChannelId(groupId, CHANNEL_HEAT_SOURCE_RETURN_TEMPERATURE),
                HEAT_SOURCE_RETURN_TEMPERATURE, StateMappers::temperature));
        bindings.add(ChannelResourceBinding.readOnly(groupChannelId(groupId, CHANNEL_HEAT_SOURCE_NUMBER_OF_STARTS),
                HEAT_SOURCE_NUMBER_OF_STARTS, StateMappers::count));
        bindings.add(
                ChannelResourceBinding.readOnly(groupChannelId(groupId, CHANNEL_HEAT_SOURCE_WORKING_TIME_TOTAL_SYSTEM),
                        HEAT_SOURCE_WORKING_TIME_TOTAL_SYSTEM, StateMappers.durationAs(Units.HOUR)));
    }

    private void addChannel(List<Channel> channels, String groupId, String channelId, String acceptedItemType,
            String channelTypeId) {
        ChannelUID channelUID = new ChannelUID(thing.getUID(), groupId, channelId);
        ChannelTypeUID channelTypeUID = new ChannelTypeUID(BINDING_ID, channelTypeId);
        channels.add(ChannelBuilder.create(channelUID, acceptedItemType).withType(channelTypeUID).build());
    }

    /** Matches the format {@link ChannelUID#getId()} returns for a channel that belongs to a group. */
    private String groupChannelId(String groupId, String channelId) {
        return groupId + "#" + channelId;
    }

    /**
     * Maps the PointT API's DHW operation mode String value onto the {@code dhw-operation-mode}
     * channel's Number code. An unrecognized value is logged and reported as
     * {@link org.openhab.core.types.UnDefType#UNDEF} rather than failing the whole poll.
     *
     * <p>
     * ADR-008 "Type-Aware Resource State Mapping": takes a {@link ResourceValue} like every other
     * {@code ChannelResourceBinding} reader now does, but - unlike {@link StateMappers#onOff} -
     * does not need to branch on the declared type; this resource is always read as a String.
     */
    // Package-private (not private) so HeatpumpHandlerTest can exercise this mapping directly with
    // a @ParameterizedTest, per rules/testing-rules.md, without going through the full HTTP poll
    // cycle just to test a pure conversion.
    State toDhwOperationModeState(ResourceValue resource) {
        return dhwOperationMode.toState(resource);
    }

    /**
     * Maps the PointT API's compressor status String onto the {@code compressor-status} channel's
     * Number code. An unrecognized value is logged and reported as
     * {@link org.openhab.core.types.UnDefType#UNDEF} rather than failing the whole poll.
     */
    // Package-private (not private) so HeatpumpHandlerTest can exercise this mapping directly with
    // a @ParameterizedTest, per rules/testing-rules.md.
    State toCompressorStatusState(ResourceValue resource) {
        return compressorStatus.toState(resource);
    }

    JsonElement toDhwOperationModeJson(Command command) {
        return dhwOperationMode.toJson(command);
    }

    @Override
    public void dispose() {
        // $QA: cancel a still-in-flight discovery task first. Without this, a rapid add/remove of
        // this thing could let discoverCircuitsAndStartPolling() finish *after* dispose() and call
        // updateThing()/updateStatus() on an already-disposed handler.
        ScheduledFuture<?> discovery = discoveryFuture;
        if (discovery != null) {
            discovery.cancel(true);
        }
        discoveryFuture = null;

        ResourcePollingSupport support = pollingSupport;
        if (support != null) {
            support.stop();
        }
        pollingSupport = null;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        ResourcePollingSupport support = pollingSupport;
        if (support == null) {
            updateStatus(ThingStatus.OFFLINE, ThingStatusDetail.HANDLER_INITIALIZING_ERROR);
            return;
        }
        if (command instanceof RefreshType) {
            scheduler.execute(support::poll);
            return;
        }
        support.handleCommand(channelUID.getId(), command);
    }

    private @Nullable GatewayHandler getGatewayHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        return bridge.getHandler() instanceof GatewayHandler handler ? handler : null;
    }
}
