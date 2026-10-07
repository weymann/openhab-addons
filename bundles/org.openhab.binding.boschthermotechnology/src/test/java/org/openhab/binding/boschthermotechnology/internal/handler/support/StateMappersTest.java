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

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.State;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonPrimitive;

/**
 * Parameterized unit tests for the {@code ResourceValue -> State} reader functions in
 * {@link StateMappers}, per the mapping-table testing rule in {@code rules/testing-rules.md}.
 *
 * <p>
 * ADR-008 "Type-Aware Resource State Mapping": every reader now takes a {@link ResourceValue}
 * (gateway-declared {@code type} + raw JSON {@code value}) instead of a bare {@code JsonElement}.
 * The declared type only matters to {@link StateMappers#onOff} - the other readers' tests pass a
 * representative, but functionally irrelevant, declared type alongside the value.
 *
 * @author Bernd Weymann - Initial contribution
 */
class StateMappersTest {

    @ParameterizedTest
    @CsvSource({ "21.5, 21.5", "0, 0.0", "-5.3, -5.3" })
    void temperatureMapsRawNumberToCelsiusQuantity(double raw, double expected) {
        State state = StateMappers.temperature(new ResourceValue("floatValue", new JsonPrimitive(raw)));
        assertEquals(new org.openhab.core.library.types.QuantityType<>(expected, SIUnits.CELSIUS), state);
    }

    @ParameterizedTest
    @CsvSource({ "60, 60.0", "0, 0.0" })
    void minutesMapsRawNumberToMinuteQuantity(double raw, double expected) {
        State state = StateMappers.minutes(new ResourceValue("floatValue", new JsonPrimitive(raw)));
        assertEquals(new org.openhab.core.library.types.QuantityType<>(expected, Units.MINUTE), state);
    }

    @ParameterizedTest
    @CsvSource({ "true, ON", "false, OFF" })
    void onOffMapsBooleanPrimitiveDirectly(boolean raw, OnOffType expected) {
        // The literal-JSON-boolean fast path is independent of the declared type (ADR-008) - an
        // unrecognized/irrelevant type string here must not prevent it from being taken.
        State state = StateMappers
                .onOff(new ResourceValue("irrelevant-for-the-boolean-fast-path", new JsonPrimitive(raw)));
        assertEquals(expected, state);
    }

    @ParameterizedTest
    @CsvSource({ "1, ON", "0, OFF" })
    void onOffMapsNonZeroNumberToOnForFloatOrIntDeclaredType(int raw, OnOffType expected) {
        State state = StateMappers.onOff(new ResourceValue("floatValue", new JsonPrimitive(raw)));
        assertEquals(expected, state);
    }

    @ParameterizedTest
    @CsvSource({ "start, ON", "on, ON", "true, ON", "stop, OFF", "off, OFF", "false, OFF", "ON, ON", "STOP, OFF" })
    void onOffMapsKnownStringValuesCaseInsensitivelyForStringDeclaredType(String raw, OnOffType expected) {
        // Regression test: dhwCircuits/{id}/charge declares type "stringValue" and reports
        // "start"/"stop" rather than a boolean or 0/1 number. Before ADR-008, onOff() had no
        // declared-type information at all and fell through to value.getAsInt(), throwing a
        // NumberFormatException that escaped ResourcePollingSupport.poll()'s per-binding try/catch,
        // aborting the whole poll cycle and leaving the Thing stuck at UNKNOWN forever.
        State state = StateMappers.onOff(new ResourceValue("stringValue", new JsonPrimitive(raw)));
        assertEquals(expected, state);
    }

    @ParameterizedTest
    @CsvSource({ "refEnum", "booleanValue", "unknownFutureType" })
    void onOffMapsUnrecognizedDeclaredTypeToUndefWithoutThrowing(String unrecognizedType) {
        // ADR-008: an unrecognized declared type must not attempt a numeric/string parse that
        // could throw - it degrades to UNDEF instead, mirroring
        // HeatpumpHandler.toDhwOperationModeState's handling of an unrecognized enum value.
        // "stop" is deliberately a value that would previously have thrown via getAsInt().
        State state = StateMappers.onOff(new ResourceValue(unrecognizedType, new JsonPrimitive("stop")));
        assertEquals(UnDefType.UNDEF, state);
    }

    @org.junit.jupiter.api.Test
    void rawStringUsesPrimitiveValueWhenJsonIsPrimitive() {
        State state = StateMappers.rawString(new ResourceValue("stringValue", new JsonPrimitive("Comfort")));
        assertEquals(new org.openhab.core.library.types.StringType("Comfort"), state);
    }

    @org.junit.jupiter.api.Test
    void rawStringFallsBackToJsonToStringWhenNotPrimitive() {
        com.google.gson.JsonObject object = new com.google.gson.JsonObject();
        object.addProperty("nested", "value");
        State state = StateMappers.rawString(new ResourceValue("refEnum", object));
        assertEquals(new org.openhab.core.library.types.StringType(object.toString()), state);
    }

    @org.junit.jupiter.api.Test
    void hasEntriesAndEntryCountReadReferencesObject() {
        com.google.gson.JsonObject object = new com.google.gson.JsonObject();
        com.google.gson.JsonArray array = new com.google.gson.JsonArray();
        array.add("/notifications/n1");
        array.add("/notifications/n2");
        object.add("references", array);
        ResourceValue resource = new ResourceValue("refEnum", object);
        assertEquals(OnOffType.ON, StateMappers.hasEntries(resource));
        assertEquals(new org.openhab.core.library.types.DecimalType(2), StateMappers.entryCount(resource));
    }

    @org.junit.jupiter.api.Test
    void hasEntriesAndEntryCountHandleEmptyAndPlainArrays() {
        ResourceValue empty = new ResourceValue("refEnum", new com.google.gson.JsonArray());
        assertEquals(OnOffType.OFF, StateMappers.hasEntries(empty));
        assertEquals(new org.openhab.core.library.types.DecimalType(0), StateMappers.entryCount(empty));
    }

    @org.junit.jupiter.api.Test
    void hasEntriesAndEntryCountReportUndefForNonList() {
        ResourceValue scalar = new ResourceValue("stringValue", new JsonPrimitive("x"));
        assertEquals(UnDefType.UNDEF, StateMappers.hasEntries(scalar));
        assertEquals(UnDefType.UNDEF, StateMappers.entryCount(scalar));
    }

    @ParameterizedTest
    @CsvSource({ "off,OFF", "OFF,OFF", "on,ON", "heating,ON", "active,ON" })
    void activeUnlessOffInterpretsStrings(String wire, String expected) {
        assertEquals(OnOffType.valueOf(expected),
                StateMappers.activeUnlessOff(new ResourceValue("stringValue", new JsonPrimitive(wire))));
    }

    @org.junit.jupiter.api.Test
    void activeUnlessOffMapsBooleanAndRejectsObjects() {
        assertEquals(OnOffType.ON, StateMappers.activeUnlessOff(new ResourceValue("x", new JsonPrimitive(true))));
        assertEquals(UnDefType.UNDEF,
                StateMappers.activeUnlessOff(new ResourceValue("x", new com.google.gson.JsonObject())));
    }
}
