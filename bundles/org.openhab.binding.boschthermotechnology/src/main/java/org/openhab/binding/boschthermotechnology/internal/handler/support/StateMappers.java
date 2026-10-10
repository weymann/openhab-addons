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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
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

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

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
 * <p>
 * ADR-014 "Resource Envelope, Resource Absence and Gateway-Declared Units" added the declared
 * {@code unitOfMeasure} to the same {@link ResourceValue} and made {@link #hasEntries}/
 * {@link #entryCount} read every list shape the gateway uses, so time resources are converted
 * ({@link #durationAs}) and list resources are counted correctly instead of being assumed.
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

    /**
     * Creates a reader for a time resource that converts the gateway-declared {@code unitOfMeasure}
     * into the unit the channel publishes, so one channel never mixes units - e.g.
     * {@code heatSources/workingTime/totalSystem} declares {@code "s"} while its channel publishes
     * hours (ADR-014).
     *
     * <p>
     * A missing or unknown declared unit is logged at {@code DEBUG} and reported as
     * {@link UnDefType#UNDEF}, following the ADR-013 convention of making a wrong assumption visible
     * in the log instead of silently publishing a value in the wrong unit.
     *
     * @param targetUnit the unit the bound channel publishes - one of {@link Units#SECOND},
     *            {@link Units#MINUTE} or {@link Units#HOUR}
     * @return the reader to pass to a {@code ChannelResourceBinding}
     * @throws IllegalArgumentException if {@code targetUnit} is not a supported time unit. This is a
     *             programming error in the handler's binding table, not a gateway problem, so it fails
     *             fast instead of publishing wrong values.
     */
    public static Function<ResourceValue, State> durationAs(Unit<?> targetUnit) {
        double targetSeconds = secondsPer(targetUnit);
        return resource -> {
            Unit<?> declaredUnit = timeUnit(resource.unit());
            if (declaredUnit == null) {
                LOGGER.debug("Resource declares no known time unit ('{}', value={}), reporting UNDEF", resource.unit(),
                        resource.value());
                return UnDefType.UNDEF;
            }
            return new QuantityType<>(resource.value().getAsDouble() * secondsPer(declaredUnit) / targetSeconds,
                    targetUnit);
        };
    }

    /**
     * @return the time unit the gateway's {@code unitOfMeasure} string denotes, or {@code null} if it
     *         is missing or not a time unit this binding knows
     */
    private static @Nullable Unit<?> timeUnit(String declaredUnit) {
        return switch (declaredUnit.trim().toLowerCase(Locale.ROOT)) {
            case "s", "sec", "secs", "second", "seconds" -> Units.SECOND;
            case "min", "mins", "minute", "minutes" -> Units.MINUTE;
            case "h", "hr", "hrs", "hour", "hours" -> Units.HOUR;
            default -> null;
        };
    }

    /**
     * @return the number of seconds one unit of {@code unit} represents
     * @throws IllegalArgumentException if {@code unit} is not a supported time unit
     */
    private static double secondsPer(Unit<?> unit) {
        if (Units.SECOND.equals(unit)) {
            return 1;
        }
        if (Units.MINUTE.equals(unit)) {
            return 60;
        }
        if (Units.HOUR.equals(unit)) {
            return 3600;
        }
        throw new IllegalArgumentException("Unsupported time unit " + unit);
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
     * ON if a list resource has at least one non-blank entry, OFF if it has none (ADR-013). Reads
     * every list shape the gateway uses: a bare JSON array, an object's {@code references} array and
     * an object's {@code values} array (ADR-014). Blank entries are ignored because the gateway pads an
     * inactive list - {@code holidayMode/activeModes} answers {@code "values":[""]} while no holiday
     * mode is set, which must not be reported as an active mode. Any other value shape is logged and
     * reported as {@link UnDefType#UNDEF}.
     */
    public static State hasEntries(ResourceValue resource) {
        List<JsonElement> entries = listEntries(resource.value());
        if (entries == null) {
            logNotAList(resource);
            return UnDefType.UNDEF;
        }
        return OnOffType.from(!entries.isEmpty());
    }

    /**
     * Number of non-blank entries of a list resource as a plain number (ADR-013), reading the same
     * three list shapes as {@link #hasEntries} (ADR-014). Any other value shape is logged and reported
     * as {@link UnDefType#UNDEF}.
     */
    public static State entryCount(ResourceValue resource) {
        List<JsonElement> entries = listEntries(resource.value());
        if (entries == null) {
            logNotAList(resource);
            return UnDefType.UNDEF;
        }
        return new DecimalType(entries.size());
    }

    /** The keys an object-shaped list resource may carry its entries under (ADR-014). */
    private static final List<String> LIST_ENTRY_KEYS = List.of("references", "values");

    /**
     * @return the non-blank entries of a list resource, or {@code null} if {@code value} is not a list
     *         shape at all
     */
    private static @Nullable List<JsonElement> listEntries(JsonElement value) {
        JsonArray array = null;
        if (value.isJsonArray()) {
            array = value.getAsJsonArray();
        } else if (value.isJsonObject()) {
            JsonObject object = value.getAsJsonObject();
            for (String key : LIST_ENTRY_KEYS) {
                JsonElement candidate = object.get(key);
                if (candidate != null && candidate.isJsonArray()) {
                    array = candidate.getAsJsonArray();
                    break;
                }
            }
        }
        if (array == null) {
            return null;
        }
        List<JsonElement> entries = new ArrayList<>(array.size());
        for (JsonElement entry : array) {
            if (isNotBlank(entry)) {
                entries.add(entry);
            }
        }
        return entries;
    }

    /**
     * @return {@code false} for JSON null and for a blank String - the gateway's "no entry"
     *         placeholder - and {@code true} for every other entry
     */
    private static boolean isNotBlank(JsonElement entry) {
        if (entry.isJsonNull()) {
            return false;
        }
        if (entry.isJsonPrimitive() && entry.getAsJsonPrimitive().isString()) {
            return !entry.getAsString().isBlank();
        }
        return true;
    }

    private static void logNotAList(ResourceValue resource) {
        LOGGER.debug("Resource of type '{}' is not a list (value={}), reporting UNDEF", resource.type(),
                resource.value());
    }

    /**
     * OFF if the value is the String {@code "off"} (case-insensitive), ON for every other String -
     * the interpretation the vendor app applies to {@code heatSources/chStatus}, which only ever tests
     * for {@code "off"} (ADR-013), and to {@code system/silentMode/enabled}, whose declared
     * {@code allowedValues} are {@code off}/{@code auto}/{@code on}: a {@code Switch} cannot express
     * three states, so {@code auto} is reported as ON rather than as an inactive mode (ADR-014). A
     * JSON boolean maps directly; anything else is reported as {@link UnDefType#UNDEF}.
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
}
