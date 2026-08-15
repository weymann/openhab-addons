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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HEAT_SOURCE_TYPE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.SYSTEM_TYPE;

import java.util.Optional;

import org.eclipse.jetty.http.HttpStatus;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;

import com.google.gson.JsonPrimitive;

/**
 * Tests for {@link SystemTypeDetector} - see the scenarios in
 * {@code docs/changes/energy-monitoring-system-type-gating/specs/discovery/spec.md}.
 *
 * @author Bernd Weymann - Initial contribution
 */
class SystemTypeDetectorTest {

    private final PointTApiClient apiClient = mock(PointTApiClient.class);
    private final SystemTypeDetector detector = new SystemTypeDetector();

    @ParameterizedTest
    @CsvSource({ "boiler, BOILER", "heatpump_single, HEAT_PUMP", "heatpump_cascade, HEAT_PUMP" })
    void whenSystemTypeIsRecognizedThenFallbackIsNotProbed(String value, SystemType expected) throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive(value))));

        // Act
        SystemType result = detector.detect(apiClient, "token", "gw1");

        // Assert
        assertEquals(expected, result);
        verify(apiClient, never()).tryGetResource(any(), any(), eq(HEAT_SOURCE_TYPE));
    }

    @Test
    void whenSystemTypeIsAbsentThenFallsBackToHeatSourceType() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE))).thenReturn(Optional.empty());
        when(apiClient.tryGetResource(any(), any(), eq(HEAT_SOURCE_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive("Heatpump"))));

        // Act
        SystemType result = detector.detect(apiClient, "token", "gw1");

        // Assert
        assertEquals(SystemType.HEAT_PUMP, result);
    }

    @ParameterizedTest
    @CsvSource({ "Heatpump, HEAT_PUMP", "OilBoiler, BOILER", "GasBoiler, BOILER", "unknownBoiler, BOILER" })
    void whenSystemTypeIsUnrecognizedThenFallsBackAndResolvesHeatSourceType(String fallbackValue, SystemType expected)
            throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive("eHybrid"))));
        when(apiClient.tryGetResource(any(), any(), eq(HEAT_SOURCE_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive(fallbackValue))));

        // Act
        SystemType result = detector.detect(apiClient, "token", "gw1");

        // Assert
        assertEquals(expected, result);
    }

    @Test
    void whenBothProbesAreAbsentThenSystemTypeIsUnknown() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE))).thenReturn(Optional.empty());
        when(apiClient.tryGetResource(any(), any(), eq(HEAT_SOURCE_TYPE))).thenReturn(Optional.empty());

        // Act
        SystemType result = detector.detect(apiClient, "token", "gw1");

        // Assert
        assertEquals(SystemType.UNKNOWN, result);
    }

    @Test
    void whenNeitherProbeIsRecognizedThenSystemTypeIsUnknown() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive("unknown"))));
        when(apiClient.tryGetResource(any(), any(), eq(HEAT_SOURCE_TYPE)))
                .thenReturn(Optional.of(new ResourceDto("x", "stringValue", 0, new JsonPrimitive("No_Appliance"))));

        // Act
        SystemType result = detector.detect(apiClient, "token", "gw1");

        // Assert
        assertEquals(SystemType.UNKNOWN, result);
    }

    @Test
    void whenSystemTypeProbeFailsWithNonNotFoundThenExceptionPropagatesWithoutFallback() throws Exception {
        // Arrange
        when(apiClient.tryGetResource(any(), any(), eq(SYSTEM_TYPE)))
                .thenThrow(new PointTApiException("boom", HttpStatus.INTERNAL_SERVER_ERROR_500));

        // Act & Assert
        assertThrows(PointTApiException.class, () -> detector.detect(apiClient, "token", "gw1"));
        verify(apiClient, never()).tryGetResource(any(), any(), eq(HEAT_SOURCE_TYPE));
    }
}
