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

import org.eclipse.jdt.annotation.NonNullByDefault;

import com.google.gson.JsonElement;

/**
 * The {@link ResourceValue} pairs a PointT resource's raw JSON {@code value} with the {@code type}
 * string the gateway itself declared for it (e.g. {@code "stringValue"}, {@code "floatValue"} -
 * see {@link org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto#type}), so a
 * {@link ChannelResourceBinding}'s {@code stateReader} can branch on the gateway's own type
 * declaration instead of sniffing the value's JSON shape or guessing a fallback interpretation.
 *
 * <p>
 * ADR-008 "Type-Aware Resource State Mapping": introduced after the {@code dhwCircuits/dhw1/charge}
 * incident (2026-08-15), where {@code StateMappers.onOff(JsonElement)} received a {@code "stop"}
 * String value, did not recognize it as boolean, and fell back to {@code JsonElement.getAsInt()},
 * throwing an uncaught {@code NumberFormatException} that escaped
 * {@code ResourcePollingSupport.poll()}'s per-binding loop and left the Thing stuck at
 * {@code UNKNOWN} forever.
 *
 * @param type the gateway-declared value type (empty string if the gateway omitted it) - see
 *            ADR-008 for which type strings are confirmed against a live gateway vs. assumed
 * @param unit the gateway-declared {@code unitOfMeasure} of this resource (empty string if the
 *            gateway omitted it or the resource has no unit) - added by ADR-014 so a reader can
 *            convert the value into the unit its channel publishes instead of assuming one
 * @param value the resource's raw JSON value; never {@code null} - {@code ResourcePollingSupport}
 *            reports {@link org.openhab.core.types.UnDefType#NULL} directly without invoking the
 *            reader when a resource's value is absent
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public record ResourceValue(String type, String unit, JsonElement value) {

    /**
     * Convenience for callers that have no unit to declare - a resource without a
     * {@code unitOfMeasure}, or a test exercising a reader that does not look at the unit.
     */
    public ResourceValue(String type, JsonElement value) {
        this(type, "", value);
    }
}
