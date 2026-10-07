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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;
import org.openhab.core.library.types.DecimalType;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.types.UnDefType;

import com.google.gson.JsonPrimitive;

/**
 * Tests for {@link OptionMapping}.
 *
 * @author Dev - Initial contribution
 */
@NonNullByDefault
class OptionMappingTest {

    private static ResourceValue string(String value) {
        return new ResourceValue("stringValue", new JsonPrimitive(value));
    }

    private final OptionMapping mapping = OptionMapping.ofWireValues("test", "auto", "idle", "heating");

    @Test
    void readMapsWireValueToIndex() {
        assertEquals(new DecimalType(2), mapping.toState(string("heating")));
    }

    @Test
    void readIsCaseInsensitive() {
        assertEquals(new DecimalType(1), mapping.toState(string("IDLE")));
    }

    @Test
    void unknownValueIsUndefAndRepeatable() {
        assertEquals(UnDefType.UNDEF, mapping.toState(string("surprise")));
        assertEquals(UnDefType.UNDEF, mapping.toState(string("surprise")));
    }

    @Test
    void writeUsesDeclaredSpellingByDefault() {
        assertEquals("idle", mapping.toJson(new DecimalType(1)).getAsString());
    }

    @Test
    void writeUsesLastObservedSpelling() {
        mapping.toState(string("Heating"));
        assertEquals("Heating", mapping.toJson(new DecimalType(2)).getAsString());
    }

    @Test
    void writeRejectsOutOfRangeAndWrongCommandType() {
        assertThrows(IllegalArgumentException.class, () -> mapping.toJson(new DecimalType(3)));
        assertThrows(IllegalArgumentException.class, () -> mapping.toJson(new DecimalType(-1)));
        assertThrows(IllegalArgumentException.class, () -> mapping.toJson(OnOffType.ON));
    }

    @Test
    void duplicateWireValuesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> OptionMapping.ofWireValues("dup", "a", "A"));
    }
}
