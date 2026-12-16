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

import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_VENTILATION_FILTER_REMAINING_TIME;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_VENTILATION_OPERATION_MODE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.VENTILATION_FILTER_REMAINING_TIME;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.VENTILATION_OPERATION_MODE;

import java.util.List;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.boschthermotechnology.internal.config.SubThingConfiguration;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ChannelResourceBinding;
import org.openhab.binding.boschthermotechnology.internal.handler.support.OptionMapping;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ResourcePollingSupport;
import org.openhab.binding.boschthermotechnology.internal.handler.support.StateMappers;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ThingStatusUpdater;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.Thing;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseThingHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;

/**
 * The {@link VentilationZoneHandler} represents one HRV ventilation zone of a gateway - discovered
 * identically whether the same gateway also has a {@code heatpump} child
 * ({@code HeatPump-With-Ventilation-*} {@code SystemType}) or is a standalone HRV unit
 * ({@code Ventilation} {@code SystemType}), see ADR-006. Hardcoded to {@code zone1}, the only
 * ventilation zone id ever observed in the app analysis.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class VentilationZoneHandler extends BaseThingHandler {

    private @Nullable ResourcePollingSupport pollingSupport;

    public VentilationZoneHandler(Thing thing) {
        super(thing);
    }

    @Override
    public void initialize() {
        SubThingConfiguration config = getConfigAs(SubThingConfiguration.class);
        if (config.gatewayId.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "gatewayId must not be empty");
            return;
        }

        GatewayHandler gatewayHandler = getGatewayHandler();
        if (gatewayHandler == null) {
            updateStatus(ThingStatusDetail.BRIDGE_OFFLINE);
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);

        // wire values confirmed in the vendor app; order = Number code (see thing-types.xml)
        OptionMapping operationMode = OptionMapping.ofWireValues(CHANNEL_VENTILATION_OPERATION_MODE, "off", "time",
                "dem", "min", "red", "nom", "max", "party", "fallAsleep", "powerVent", "exhaustOnly", "fireplace",
                "freefct");

        List<ChannelResourceBinding> bindings = List.of(
                ChannelResourceBinding.readWrite(CHANNEL_VENTILATION_OPERATION_MODE, VENTILATION_OPERATION_MODE,
                        operationMode::toState, operationMode::toJson),
                ChannelResourceBinding.readOnly(CHANNEL_VENTILATION_FILTER_REMAINING_TIME,
                        VENTILATION_FILTER_REMAINING_TIME, StateMappers::minutes));

        ResourcePollingSupport support = new ResourcePollingSupport(this::updateState,
                ThingStatusUpdater.of(this::updateStatus, this::updateStatus), gatewayHandler, config.gatewayId,
                bindings);
        pollingSupport = support;
        support.start(scheduler, config.refreshInterval);
    }

    @Override
    public void dispose() {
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
            updateStatus(ThingStatus.OFFLINE);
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
