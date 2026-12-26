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
package org.openhab.binding.boschthermotechnology.internal;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.WWWAuthenticationProtocolHandler;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.openhab.core.io.net.http.HttpClientFactory;
import org.openhab.core.storage.StorageService;

/**
 * Unit tests for the Local API client lifecycle in {@link BoschThermotechnologyHandlerFactory}.
 *
 * <p>
 * {@code @SuppressWarnings("null")}: Mockito is not designed with null type annotations in mind.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class BoschThermotechnologyHandlerFactoryTest {

    /** Mirrors the check in openHAB core's {@code WebClientFactoryImpl}, which a mocked factory skips. */
    private static final String VALID_CONSUMER_NAME = "[a-zA-Z0-9_-]{4,20}";

    private final HttpClientFactory httpClientFactory = mock(HttpClientFactory.class);

    private BoschThermotechnologyHandlerFactory createFactory(HttpClient localApiHttpClient) {
        when(httpClientFactory.createHttpClient(anyString(), any())).thenReturn(localApiHttpClient);
        return new BoschThermotechnologyHandlerFactory(httpClientFactory, mock(StorageService.class));
    }

    @Test
    void whenActivatedThenConsumerNameIsAcceptedByCore() {
        ArgumentCaptor<String> consumerName = ArgumentCaptor.forClass(String.class);

        createFactory(mock(HttpClient.class, RETURNS_DEEP_STUBS));

        verify(httpClientFactory).createHttpClient(consumerName.capture(), any());
        assertTrue(consumerName.getValue().matches(VALID_CONSUMER_NAME), consumerName.getValue());
    }

    @Test
    void whenActivatedThenLocalApiClientRunsUntilDeactivated() {
        HttpClient localApiHttpClient = new HttpClient();

        BoschThermotechnologyHandlerFactory factory = createFactory(localApiHttpClient);

        assertTrue(localApiHttpClient.isStarted());
        factory.deactivate();
        assertTrue(localApiHttpClient.isStopped());
    }

    @Test
    void whenActivatedThenAuthenticationHandlerIsRemoved() {
        HttpClient localApiHttpClient = new HttpClient();

        BoschThermotechnologyHandlerFactory factory = createFactory(localApiHttpClient);

        try {
            assertNull(localApiHttpClient.getProtocolHandlers().remove(WWWAuthenticationProtocolHandler.NAME));
        } finally {
            factory.deactivate();
        }
    }

    @Test
    void whenLocalApiClientFailsToStartThenFactoryIsStillCreated() throws Exception {
        HttpClient localApiHttpClient = mock(HttpClient.class);
        doThrow(new IllegalStateException("simulated start failure")).when(localApiHttpClient).start();

        assertDoesNotThrow(() -> createFactory(localApiHttpClient));
    }
}
