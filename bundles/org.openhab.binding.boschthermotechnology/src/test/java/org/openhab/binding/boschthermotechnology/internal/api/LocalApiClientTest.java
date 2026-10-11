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
import static org.mockito.Mockito.mock;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.junit.jupiter.api.Test;

import com.google.gson.Gson;

/**
 * Unit tests for the address handling of {@link LocalApiClient}: both ports are derived from the one
 * address the user configures or mDNS delivers, so a pasted URL or an accidentally included port must
 * not produce a malformed endpoint (ADR-016).
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class LocalApiClientTest {

    private LocalApiClient client(String address) {
        return new LocalApiClient(mock(HttpClient.class), new Gson(), address);
    }

    @Test
    void aBareAddressGetsTheResourcePort() {
        assertEquals("https://192.0.2.10:9443", client("192.0.2.10").getResourceBaseUrl());
        assertEquals("https://gateway.local:9443", client("gateway.local").getResourceBaseUrl());
    }

    @Test
    void surroundingWhitespaceIsIgnored() {
        assertEquals("https://192.0.2.10:9443", client("  192.0.2.10  ").getResourceBaseUrl());
    }

    @Test
    void aPastedUrlIsReducedToItsHost() {
        assertEquals("https://192.0.2.10:9443", client("https://192.0.2.10").getResourceBaseUrl());
        assertEquals("https://192.0.2.10:9443", client("http://192.0.2.10/").getResourceBaseUrl());
        assertEquals("https://gateway.local:9443", client("https://gateway.local/some/path").getResourceBaseUrl());
    }

    @Test
    void anIncludedPortIsReplacedByTheApiPort() {
        assertEquals("https://192.0.2.10:9443", client("192.0.2.10:9442").getResourceBaseUrl());
        assertEquals("https://192.0.2.10:9443", client("https://192.0.2.10:9443").getResourceBaseUrl());
    }

    @Test
    void anIpv6LiteralKeepsItsBrackets() {
        assertEquals("https://[fe80::1]:9443", client("[fe80::1]").getResourceBaseUrl());
        assertEquals("https://[fe80::1]:9443", client("[fe80::1]:9442").getResourceBaseUrl());
    }
}
