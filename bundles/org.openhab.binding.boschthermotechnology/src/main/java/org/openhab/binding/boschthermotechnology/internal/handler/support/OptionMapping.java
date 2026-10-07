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
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonElement;
import com.google.gson.JsonPrimitive;

/**
 * The {@link OptionMapping} maps the String values of a PointT enumeration resource onto the
 * numeric codes of a {@code Number} channel with {@code option} entries, and back (see ADR-013).
 * The numeric code of a value is its position in the list passed to
 * {@link #ofWireValues(String, String...)}.
 *
 * <p>
 * Reading is case-insensitive. A value that is not part of the mapping is reported as
 * {@link UnDefType#UNDEF} and logged - the first occurrence of each unknown value at {@code INFO},
 * repeats at {@code DEBUG} - so a mapping can be completed from a log excerpt. Writing sends the
 * spelling last observed on read for that option (if any), otherwise the spelling declared here, so
 * a wrong guess about letter case in the declared spelling is corrected as soon as the gateway has
 * reported the value once.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public final class OptionMapping {

    private final Logger logger = LoggerFactory.getLogger(OptionMapping.class);

    private final String name;
    private final List<String> wireValues;
    private final Map<String, Integer> codeByLowerCaseWireValue = new HashMap<>();
    private final Map<Integer, String> observedSpelling = new ConcurrentHashMap<>();
    private final Set<String> reportedUnmappedValues = ConcurrentHashMap.newKeySet();

    private OptionMapping(String name, List<String> wireValues) {
        this.name = name;
        this.wireValues = List.copyOf(wireValues);
        for (int code = 0; code < this.wireValues.size(); code++) {
            String lowerCase = this.wireValues.get(code).toLowerCase(Locale.ROOT);
            if (codeByLowerCaseWireValue.put(lowerCase, code) != null) {
                throw new IllegalArgumentException("duplicate wire value " + lowerCase + " in mapping " + name);
            }
        }
    }

    /**
     * @param name a label used in log messages, e.g. the channel id
     * @param wireValues the values the PointT API uses, in the order of their numeric codes
     *            (the first value is code {@code 0})
     * @throws IllegalArgumentException if two wire values only differ in letter case
     */
    public static OptionMapping ofWireValues(String name, String... wireValues) {
        return new OptionMapping(name, List.of(wireValues));
    }

    /** Reader for {@link ChannelResourceBinding}: wire String to numeric option code. */
    public State toState(ResourceValue resource) {
        JsonElement value = resource.value();
        if (!value.isJsonPrimitive()) {
            logger.debug("{}: expected a String value but got {}, reporting UNDEF", name, value);
            return UnDefType.UNDEF;
        }
        String raw = value.getAsString();
        Integer code = codeByLowerCaseWireValue.get(raw.toLowerCase(Locale.ROOT));
        if (code == null) {
            if (reportedUnmappedValues.add(raw)) {
                logger.info("{}: gateway reported value '{}' that is not part of the option mapping {}, "
                        + "reporting UNDEF - please report this value", name, raw, wireValues);
            } else {
                logger.debug("{}: unmapped value '{}', reporting UNDEF", name, raw);
            }
            return UnDefType.UNDEF;
        }
        observedSpelling.put(code, raw);
        return new DecimalType(code);
    }

    /**
     * Writer for {@link ChannelResourceBinding}: numeric option code to wire String.
     *
     * @throws IllegalArgumentException if {@code command} is not a {@link DecimalType} or its code is
     *             not part of this mapping
     */
    public JsonElement toJson(Command command) {
        if (!(command instanceof DecimalType decimal)) {
            throw new IllegalArgumentException(
                    "Unsupported command type " + command.getClass().getSimpleName() + " for " + name);
        }
        int code = decimal.intValue();
        if (code < 0 || code >= wireValues.size()) {
            throw new IllegalArgumentException("Unknown option code " + code + " for " + name);
        }
        return new JsonPrimitive(observedSpelling.getOrDefault(code, wireValues.get(code)));
    }
}
