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

import java.util.function.Function;

import javax.measure.Unit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.types.Command;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * The {@link CommandWriters} class collects the generic {@code Command -> JsonElement} writer
 * functions every handler's writable {@code ChannelResourceBinding}s are built from, factored out
 * of the {@code GatewayHandler}-only {@code toJsonValue(...)} method that existed before ADR-006.
 * Domain-specific mappings with their own enumeration (e.g. the DHW operation mode Number-code
 * mapping) stay local to the handler that owns them ({@code HeatpumpHandler}) rather than living
 * here, since they are not generic conversions.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class CommandWriters {

    private CommandWriters() {
        // static factory methods only
    }

    /**
     * Accepts {@link QuantityType} or {@link DecimalType} commands, writing the plain numeric value
     * as the quantity carries it. Use {@link #numberIn(Unit)} instead for a resource whose value has
     * a unit: this writer does not convert, so a command in "the wrong" unit would be written as-is.
     *
     * @throws IllegalArgumentException if {@code command} is neither a {@link QuantityType} nor a
     *             {@link DecimalType}
     */
    public static JsonElement number(Command command) {
        if (command instanceof QuantityType<?> quantity) {
            return new JsonPrimitive(quantity.doubleValue());
        }
        if (command instanceof DecimalType decimal) {
            return new JsonPrimitive(decimal.doubleValue());
        }
        throw new IllegalArgumentException("Unsupported command type " + command.getClass().getSimpleName());
    }

    /**
     * Creates a writer for numeric channels that publish a quantity, converting a
     * {@link QuantityType} command into the unit the PointT resource itself uses before writing it -
     * e.g. {@code boostDuration} counts in hours, so a {@code 120 min} command must be written as
     * {@code 2} (ADR-014). A plain {@link DecimalType} is written unchanged, interpreted as the
     * resource's own unit.
     *
     * @param resourceUnit the unit the bound resource's value is expressed in
     * @return a writer that throws {@link IllegalArgumentException} if the command is neither a
     *         {@link QuantityType} nor a {@link DecimalType}, or if the command's unit cannot be
     *         converted into {@code resourceUnit}
     */
    public static Function<Command, JsonElement> numberIn(Unit<?> resourceUnit) {
        return command -> {
            if (command instanceof QuantityType<?> quantity) {
                // Pattern matching instead of a null check: toUnit() returns null for an
                // incompatible unit, and instanceof is false for null.
                if (quantity.toUnit(resourceUnit) instanceof QuantityType<?> converted) {
                    return new JsonPrimitive(converted.doubleValue());
                }
                throw new IllegalArgumentException(
                        "Cannot convert " + quantity + " to the resource unit " + resourceUnit);
            }
            if (command instanceof DecimalType decimal) {
                return new JsonPrimitive(decimal.doubleValue());
            }
            throw new IllegalArgumentException("Unsupported command type " + command.getClass().getSimpleName());
        };
    }

    /**
     * @throws IllegalArgumentException if {@code command} is not an {@link OnOffType}
     */
    public static JsonElement onOff(Command command) {
        if (command instanceof OnOffType onOff) {
            return new JsonPrimitive(onOff == OnOffType.ON);
        }
        throw new IllegalArgumentException("Unsupported command type " + command.getClass().getSimpleName());
    }

    /**
     * Creates a writer for on/off channels whose PointT resource is a {@code "stringValue"} with
     * resource-specific tokens instead of a JSON boolean - e.g. {@code dhwCircuits/dhw1/charge}
     * expects {@code "start"}/{@code "stop"}, {@code dhwCircuits/dhw1/reduceTempOnAlarm} expects
     * {@code "on"}/{@code "off"} (see ADR-011). Mirrors the reference implementation's
     * {@code on_value}/{@code off_value} per switch.
     *
     * @param onToken the String written for {@link OnOffType#ON}
     * @param offToken the String written for {@link OnOffType#OFF}
     * @return a writer that throws {@link IllegalArgumentException} if the command is not an
     *         {@link OnOffType}
     */
    public static Function<Command, JsonElement> onOffTokens(String onToken, String offToken) {
        return command -> {
            if (command instanceof OnOffType onOff) {
                return new JsonPrimitive(onOff == OnOffType.ON ? onToken : offToken);
            }
            throw new IllegalArgumentException("Unsupported command type " + command.getClass().getSimpleName());
        };
    }

    /**
     * @throws IllegalArgumentException if {@code command} is not a {@link StringType}
     */
    public static JsonElement string(Command command) {
        if (command instanceof StringType stringType) {
            return new JsonPrimitive(stringType.toString());
        }
        throw new IllegalArgumentException("Unsupported command type " + command.getClass().getSimpleName());
    }
}
