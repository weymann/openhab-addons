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
package org.openhab.binding.boschthermotechnology.internal.api;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.Test;

/**
 * Unit tests for {@link PathSemantics} - the mapping between the binding's canonical (cloud) resource
 * paths and the shape each backend expects. Every case pinned down here came out of the vendor's
 * K 40 RF Local API specification, except the zone `heat`/`heating` segment, which is the cloud form
 * observed live; see ADR-016.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
class PathSemanticsTest {

    private static final String BASE_URL = "https://pointt-api.example.com/pointt-api/api/v1";
    private static final String LOCAL_BASE_URL = "https://192.0.2.10:9443";

    @Test
    void cloudKeepsCanonicalPathsAndNeedsTheGatewayId() {
        assertTrue(PathSemantics.CLOUD.requiresGatewayId());
        assertEquals(BASE_URL + "/gateways/_/resource/heatSources/chStatus",
                PathSemantics.CLOUD.resourceUrl(BASE_URL, "_", "/heatSources/chStatus"));
        // A path without a leading slash is normalized instead of producing a double slash.
        assertEquals(BASE_URL + "/gateways/_/resource/system/type",
                PathSemantics.CLOUD.resourceUrl(BASE_URL, "_", "system/type"));
    }

    @Test
    void localDropsTheGatewaySegmentAndTheGatewayId() {
        assertFalse(PathSemantics.LOCAL.requiresGatewayId());
        // The Local API serves exactly one gateway, so the cloud gateway id must not appear in the URL.
        assertEquals(LOCAL_BASE_URL + "/heatSources/chStatus",
                PathSemantics.LOCAL.resourceUrl(LOCAL_BASE_URL, "_", "/heatSources/chStatus"));
    }

    @Test
    void cloudPathMappingIsTheIdentity() {
        for (String path : new String[] { "/heatSources/hs1/type", "/zones/zone1/heat/manualRoomSetpoint",
                "/recordings/heatSources/emon/total/compressor", "/system/type" }) {
            assertEquals(path, PathSemantics.CLOUD.gatewayPath(path));
            assertEquals(path, PathSemantics.CLOUD.recordingPath(path));
        }
    }

    @Test
    void localRenamesTheHeatSourceTypeLeaf() {
        // The Local API calls it heatPumpType; the cloud answers 200 for hs1/type.
        assertEquals("/heatSources/hs1/heatPumpType", PathSemantics.LOCAL.gatewayPath("/heatSources/hs1/type"));
    }

    @Test
    void localDoesNotRenameOtherHeatSourceLeaves() {
        // hs1/numberOfStarts answered 200 on the captured gateway, so it must survive unchanged.
        assertEquals("/heatSources/hs1/numberOfStarts",
                PathSemantics.LOCAL.gatewayPath("/heatSources/hs1/numberOfStarts"));
        assertEquals("/heatSources/hs1/compressor/status",
                PathSemantics.LOCAL.gatewayPath("/heatSources/hs1/compressor/status"));
        assertEquals("/heatSources/compressor/status",
                PathSemantics.LOCAL.gatewayPath("/heatSources/compressor/status"));
    }

    @Test
    void localRenamesTheZoneSegmentAndIsIdempotent() {
        assertEquals("/zones/zone1/heating/manualRoomSetpoint",
                PathSemantics.LOCAL.gatewayPath("/zones/zone1/heat/manualRoomSetpoint"));
        assertEquals("/zones/zone2/cooling/manualRoomSetpoint",
                PathSemantics.LOCAL.gatewayPath("/zones/zone2/cooling/manualRoomSetpoint"));
        // Applying it twice must not produce "heatinging".
        assertEquals("/zones/zone1/heating/manualRoomSetpoint",
                PathSemantics.LOCAL.gatewayPath("/zones/zone1/heating/manualRoomSetpoint"));
    }

    @Test
    void localTurnsTheRecordingAggregateIntoTheHeatSourceSubIdForm() {
        // The specification has no gateway-wide emon/total aggregate and excludes hs1 from its
        // RecordingHeatSourceIdParameter, so the id-less local form is the equivalent path.
        assertEquals("/recordings/heatSources/emon/hs1/compressor",
                PathSemantics.LOCAL.recordingPath("/recordings/heatSources/emon/total/compressor"));
        assertEquals("/recordings/heatSources/emon/hs1/eheater",
                PathSemantics.LOCAL.recordingPath("/recordings/heatSources/emon/total/eheater"));
    }

    @Test
    void localLeavesUnrelatedRecordingPathsAlone() {
        assertEquals("/recordings/heatSources/emon/ch/compressor",
                PathSemantics.LOCAL.recordingPath("/recordings/heatSources/emon/ch/compressor"));
        assertEquals("/recordings/heatSources/actualSupplyTemperature",
                PathSemantics.LOCAL.recordingPath("/recordings/heatSources/actualSupplyTemperature"));
    }
}
