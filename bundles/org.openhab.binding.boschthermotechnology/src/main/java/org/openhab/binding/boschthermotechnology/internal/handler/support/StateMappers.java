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

import java.util.Set;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;

/**
 * The {@link StateMappers} class collects the {@code ResourceValue -> State} reader functions
 * every handler's {@code ChannelResourceBinding}s are built from, factored out of the
 * {@code GatewayHandler}-only private methods that existed before ADR-006 so all nine handlers
 * (the {@code gateway} bridge and its eight children) can reuse them instead of re-implementing
 * the same conversions.
 *
 * <p>
 * ADR-008 "Type-Aware Resource State Mapping": every reader here takes a {@link ResourceValue}
 * (the resource's gateway-declared {@code type} plus its raw JSON {@code value}) rather than a bare
 * {@link JsonElement}. Only {@link #onOff} actually branches on the declared type; the rest ignore
 * it and keep reading the value exactly as before - the signature only changed so every reader
 * shares one functional-interface shape on {@code ChannelResourceBinding}.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class StateMappers {

    private static final Logger LOGGER = LoggerFactory.getLogger(StateMappers.class);

    private StateMappers() {
        // static factory methods only
    }

    public static State temperature(ResourceValue resource) {
        return new QuantityType<>(resource.value().getAsDouble(), SIUnits.CELSIUS);
    }

    public static State minutes(ResourceValue resource) {
        return new QuantityType<>(resource.value().getAsDouble(), Units.MINUTE);
    }

    public static State hours(ResourceValue resource) {
        return new QuantityType<>(resource.value().getAsDouble(), Units.HOUR);
    }

    public static State power(ResourceValue resource) {
        return new QuantityType<>(resource.value().getAsDouble(), Units.WATT);
    }

    public static State energy(ResourceValue resource) {
        return new QuantityType<>(resource.value().getAsDouble(), Units.KILOWATT_HOUR);
    }

    public static State count(ResourceValue resource) {
        return new DecimalType(resource.value().getAsDouble());
    }

    /**
     * Serializes any resource value to a String channel, regardless of its JSON shape. Used for
     * resources whose exact value type is not yet confirmed against a live gateway - see the
     * corresponding channel-type TODOs in {@code thing-types.xml}.
     */
    public static State rawString(ResourceValue resource) {
        JsonElement value = resource.value();
        return new StringType(value.isJsonPrimitive() ? value.getAsString() : value.toString());
    }

    /**
     * Values seen so far as the "on" side of a {@code "stringValue"}-typed on/off resource - e.g.
     * {@code dhwCircuits/dhw1/charge} reports {@code "start"}/{@code "stop"} rather than a boolean
     * or a 0/1 number. Matched case-insensitively; anything not in this set is treated as "off".
     */
    private static final Set<String> ON_STRING_VALUES = Set.of("on", "start", "true");

    /**
     * Maps a resource's value to an ON/OFF channel state using its gateway-declared type (ADR-008)
     * rather than guessing from the value's JSON shape:
     * <ul>
     * <li>a literal JSON boolean maps directly (fast path, independent of the declared type)</li>
     * <li>{@code "stringValue"} maps {@link #ON_STRING_VALUES} case-insensitively</li>
     * <li>{@code "intValue"}/{@code "floatValue"} maps zero to OFF, any other number to ON</li>
     * <li>any other declared type is logged at {@code DEBUG} and reported as
     * {@link UnDefType#UNDEF} rather than risking a parse failure on an unrecognized shape</li>
     * </ul>
     * Only {@code "stringValue"} and {@code "floatValue"} are confirmed against a live gateway
     * trace; {@code "intValue"}/{@code "booleanValue"} are included by naming-pattern analogy and
     * are not yet confirmed - see ADR-008's Open Questions.
     */
    public static State onOff(ResourceValue resource) {
        JsonElement value = resource.value();
        if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isBoolean()) {
            return OnOffType.from(value.getAsBoolean());
        }
        return switch (resource.type()) {
            case "stringValue" -> OnOffType.from(ON_STRING_VALUES.contains(value.getAsString().toLowerCase()));
            case "intValue", "floatValue" -> OnOffType.from(value.getAsInt() != 0);
            default -> {
                LOGGER.debug("Unrecognized resource type '{}' for on/off mapping (value={}), reporting UNDEF",
                        resource.type(), value);
                yield UnDefType.UNDEF;
            }
        };
    }

    /**
     * ON if a list resource ({@code "refEnum"}, entries in {@code references}) has at least one
     * entry, OFF if it is empty (ADR-013). Used for e.g. {@code holidayMode/activeModes}. Any other
     * value shape is logged and reported as {@link UnDefType#UNDEF}.
     */
    public static State hasEntries(ResourceValue resource) {
        int count = entryCount(resource.value());
        if (count < 0) {
            LOGGER.debug("Resource of type '{}' is not a list (value={}), reporting UNDEF", resource.type(),
                    resource.value());
            return UnDefType.UNDEF;
        }
        return OnOffType.from(count > 0);
    }

    /**
     * Number of entries of a list resource ({@code "refEnum"}, entries in {@code references}) as a
     * plain number (ADR-013). Used for e.g. {@code /notifications}. Any other value shape is logged
     * and reported as {@link UnDefType#UNDEF}.
     */
    public static State entryCount(ResourceValue resource) {
        int count = entryCount(resource.value());
        if (count < 0) {
            LOGGER.debug("Resource of type '{}' is not a list (value={}), reporting UNDEF", resource.type(),
                    resource.value());
            return UnDefType.UNDEF;
        }
        return new DecimalType(count);
    }

    /**
     * OFF if the value is the String {@code "off"} (case-insensitive), ON for every other String -
     * the same interpretation the vendor app applies to {@code heatSources/chStatus}, which only
     * ever tests for {@code "off"} (ADR-013). A JSON boolean maps directly; anything else is
     * reported as {@link UnDefType#UNDEF}.
     */
    public static State activeUnlessOff(ResourceValue resource) {
        JsonElement value = resource.value();
        if (value.isJsonPrimitive()) {
            if (value.getAsJsonPrimitive().isBoolean()) {
                return OnOffType.from(value.getAsBoolean());
            }
            return OnOffType.from(!"off".equalsIgnoreCase(value.getAsString()));
        }
        LOGGER.debug("Unexpected non-primitive value {} for an active/off mapping, reporting UNDEF", value);
        return UnDefType.UNDEF;
    }

    /** @return the number of list entries, or {@code -1} if the value is not a list shape */
    private static int entryCount(JsonElement value) {
        if (value.isJsonArray()) {
            return value.getAsJsonArray().size();
        }
        if (value.isJsonObject() && value.getAsJsonObject().get("references") instanceof JsonElement references
                && references.isJsonArray()) {
            return references.getAsJsonArray().size();
        }
        return -1;
    }
}
