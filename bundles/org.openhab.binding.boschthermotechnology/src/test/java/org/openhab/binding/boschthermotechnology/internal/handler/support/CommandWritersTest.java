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
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.function.Function;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.QuantityType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.library.unit.SIUnits;
import org.openhab.core.library.unit.Units;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;

import com.google.gson.JsonElement;

/**
 * Parameterized unit tests for the {@code Command -> JsonElement} writer functions in
 * {@link CommandWriters}, per the mapping-table testing rule in {@code rules/testing-rules.md}.
 *
 * @author Bernd Weymann - Initial contribution
 */
class CommandWritersTest {

    @Test
    void numberAcceptsQuantityTypeAndWritesPlainDouble() {
        JsonElement value = CommandWriters.number(new QuantityType<>(21.5, SIUnits.CELSIUS));
        assertEquals(21.5, value.getAsDouble());
    }

    @Test
    void numberAcceptsDecimalTypeAndWritesPlainDouble() {
        JsonElement value = CommandWriters.number(new DecimalType(3));
        assertEquals(3.0, value.getAsDouble());
    }

    @Test
    void numberRejectsUnsupportedCommandType() {
        assertThrows(IllegalArgumentException.class, () -> CommandWriters.number(new StringType("nope")));
    }

    @Test
    void numberInConvertsAQuantityCommandIntoTheResourceUnit() {
        // Arrange - ADR-014: boostDuration counts in hours, so a 90 min command must be written as 1.5
        Function<Command, JsonElement> writer = CommandWriters.numberIn(Units.HOUR);

        // Act
        JsonElement value = writer.apply(new QuantityType<>(90, Units.MINUTE));

        // Assert
        assertEquals(1.5, value.getAsDouble());
    }

    @Test
    void numberInWritesAPlainNumberUnchanged() {
        // A DecimalType command carries no unit, so it is interpreted as the resource's own unit.
        Function<Command, JsonElement> writer = CommandWriters.numberIn(Units.MINUTE);

        assertEquals(60.0, writer.apply(new DecimalType(60)).getAsDouble());
    }

    @Test
    void numberInRejectsACommandWhoseUnitCannotBeConverted() {
        // Arrange
        Function<Command, JsonElement> writer = CommandWriters.numberIn(Units.HOUR);

        // Act + Assert
        assertThrows(IllegalArgumentException.class, () -> writer.apply(new QuantityType<>(20, SIUnits.CELSIUS)));
    }

    @Test
    void numberInRejectsUnsupportedCommandType() {
        Function<Command, JsonElement> writer = CommandWriters.numberIn(Units.HOUR);

        assertThrows(IllegalArgumentException.class, () -> writer.apply(new StringType("nope")));
        assertThrows(IllegalArgumentException.class, () -> writer.apply(RefreshType.REFRESH));
    }

    @ParameterizedTest
    @EnumSource(OnOffType.class)
    void onOffAcceptsOnOffTypeAndWritesBoolean(OnOffType command) {
        JsonElement value = CommandWriters.onOff(command);
        assertEquals(command == OnOffType.ON, value.getAsBoolean());
    }

    @ParameterizedTest
    @CsvSource({ "ON, start", "OFF, stop" })
    void onOffTokensWritesDhwChargeStartStopStrings(OnOffType command, String expected) {
        // Arrange
        Function<Command, JsonElement> writer = CommandWriters.onOffTokens("start", "stop");

        // Act
        JsonElement value = writer.apply(command);

        // Assert
        assertEquals(expected, value.getAsString());
    }

    @ParameterizedTest
    @CsvSource({ "ON, on", "OFF, off" })
    void onOffTokensWritesOnOffStrings(OnOffType command, String expected) {
        // Arrange
        Function<Command, JsonElement> writer = CommandWriters.onOffTokens("on", "off");

        // Act
        JsonElement value = writer.apply(command);

        // Assert
        assertEquals(expected, value.getAsString());
    }

    @Test
    void onOffTokensRejectsUnsupportedCommandType() {
        // Arrange
        Function<Command, JsonElement> writer = CommandWriters.onOffTokens("start", "stop");

        // Act + Assert
        assertThrows(IllegalArgumentException.class, () -> writer.apply(new DecimalType(1)));
        assertThrows(IllegalArgumentException.class, () -> writer.apply(RefreshType.REFRESH));
    }

    @Test
    void onOffRejectsUnsupportedCommandType() {
        assertThrows(IllegalArgumentException.class, () -> CommandWriters.onOff(new DecimalType(1)));
    }

    @Test
    void stringAcceptsStringTypeAndWritesRawValue() {
        JsonElement value = CommandWriters.string(new StringType("Eco"));
        assertEquals("Eco", value.getAsString());
    }

    @Test
    void stringRejectsUnsupportedCommandType() {
        assertThrows(IllegalArgumentException.class, () -> CommandWriters.string(new DecimalType(1)));
    }

    @Test
    void allWritersRejectRefreshTypeSinceItIsNeverAWriteCommand() {
        Command refresh = RefreshType.REFRESH;
        assertThrows(IllegalArgumentException.class, () -> CommandWriters.number(refresh));
        assertThrows(IllegalArgumentException.class, () -> CommandWriters.onOff(refresh));
        assertThrows(IllegalArgumentException.class, () -> CommandWriters.string(refresh));
    }
}
