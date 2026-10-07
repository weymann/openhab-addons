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

import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_TYPE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.SYSTEM_TYPE;

import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;

/**
 * The {@link SystemTypeDetector} determines whether a gateway's heat source is a boiler or a heat
 * pump, replicating the two-probe strategy the official MyBuderus app uses for K30/K40 gateways
 * ({@code ConnectKeySystemDetectionProvider}) - see ADR-010.
 *
 * <p>
 * {@code ResourcePaths.SYSTEM_TYPE} ({@code /system/type}) is probed first; its value is matched
 * against the app's {@code ApplianceSystemType} strings. If that resource is absent (HTTP 404) or
 * its value is not recognized (including hybrid systems, deliberately treated as unrecognized -
 * see ADR-010), {@code ResourcePaths.HEAT_SOURCE_TYPE} ({@code /heatSources/hs1/type}) is probed
 * as a fallback, matched against the app's {@code HeatSourceType} strings. If neither probe yields
 * a recognized value, {@link SystemType#UNKNOWN} is returned - callers must treat that as
 * "propose nothing energy-monitoring-related" (fail-closed, ADR-010), not as a guess.
 *
 * <p>
 * Any {@link PointTApiException} other than a plain HTTP 404 (including a token rejection) is not
 * caught here and propagates to the caller, exactly like every other discovery probe in
 * {@link ChildThingDiscoveryService} - this class only treats "not found" as "try the fallback (or
 * give up)", not as a substitute for real error handling.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class SystemTypeDetector {

    private final Logger logger = LoggerFactory.getLogger(SystemTypeDetector.class);

    /**
     * @return the detected {@link SystemType} for the given gateway, or {@link SystemType#UNKNOWN}
     *         if it could not be determined from either probe
     * @throws PointTApiException on any communication/parsing failure other than HTTP 404
     */
    public SystemType detect(PointTApiClient apiClient, String accessToken, String gatewayId)
            throws PointTApiException {
        Optional<ResourceDto> systemTypeResource = apiClient.tryGetResource(accessToken, gatewayId, SYSTEM_TYPE);
        if (systemTypeResource.isPresent()) {
            SystemType detected = fromApplianceSystemType(valueOf(systemTypeResource.get()));
            if (detected != SystemType.UNKNOWN) {
                logger.debug("Gateway {} system type resolved via {} to {}", gatewayId, SYSTEM_TYPE, detected);
                return detected;
            }
            logger.debug("Gateway {} value '{}' at {} not recognized as boiler/heat-pump, falling back to {}",
                    gatewayId, valueOf(systemTypeResource.get()), SYSTEM_TYPE, HEAT_SOURCE_TYPE);
        } else {
            logger.debug("Gateway {} has no {} resource, falling back to {}", gatewayId, SYSTEM_TYPE, HEAT_SOURCE_TYPE);
        }

        Optional<ResourceDto> heatSourceTypeResource = apiClient.tryGetResource(accessToken, gatewayId,
                HEAT_SOURCE_TYPE);
        SystemType fallbackDetected = SystemType.UNKNOWN;
        if (heatSourceTypeResource.isPresent()) {
            String rawValue = valueOf(heatSourceTypeResource.get());
            fallbackDetected = fromHeatSourceType(rawValue);
            logger.debug("Gateway {} raw value '{}' at {}", gatewayId, rawValue, HEAT_SOURCE_TYPE);
        }
        logger.debug("Gateway {} system type resolved via {} fallback to {}", gatewayId, HEAT_SOURCE_TYPE,
                fallbackDetected);
        return fallbackDetected;
    }

    /**
     * Matches an {@code /system/type} value against the app's {@code ApplianceSystemType} strings.
     */
    private SystemType fromApplianceSystemType(String value) {
        return switch (value) {
            case "boiler" -> SystemType.BOILER;
            case "heatpump_single", "heatpump_cascade" -> SystemType.HEAT_PUMP;
            default -> SystemType.UNKNOWN;
        };
    }

    /**
     * Matches a {@code /heatSources/hs1/type} value against the app's {@code HeatSourceType}
     * strings.
     */
    private SystemType fromHeatSourceType(String value) {
        return switch (value) {
            case "Heatpump" -> SystemType.HEAT_PUMP;
            case "OilBoiler", "GasBoiler", "unknownBoiler" -> SystemType.BOILER;
            default -> SystemType.UNKNOWN;
        };
    }

    private static String valueOf(ResourceDto resource) {
        JsonElement value = resource.value;
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
            return value.getAsString();
        }
        return "";
    }
}
