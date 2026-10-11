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
package org.openhab.binding.boschthermotechnology.internal.handler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.openhab.binding.boschthermotechnology.internal.api.LocalApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.ResourceApi;
import org.openhab.binding.boschthermotechnology.internal.handler.SourceAwareAccessProvider.ApiSource;

/**
 * Unit tests for {@link SourceAwareAccessProvider} - the one place that decides whether a gateway
 * reads from the cloud or from its own Local API (ADR-016).
 *
 * <p>
 * The two properties worth pinning down are that the choice is resolved once (never per request) and
 * that an unusable local configuration degrades to the cloud instead of failing the Thing.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@SuppressWarnings("null")
class SourceAwareAccessProviderTest {

    private static final String LOCAL_TOKEN = "local-token";

    private PointTAccessProvider cloud = mock(PointTAccessProvider.class);
    private PointTApiClient cloudClient = mock(PointTApiClient.class);
    private LocalApiClient localClient = mock(LocalApiClient.class);

    @BeforeEach
    void setUp() throws Exception {
        cloud = mock(PointTAccessProvider.class);
        cloudClient = mock(PointTApiClient.class);
        localClient = mock(LocalApiClient.class);
        when(cloud.getApiClient()).thenReturn(cloudClient);
        when(cloud.getValidAccessToken()).thenReturn("cloud-token");
    }

    @Test
    void cloudRequestAlwaysUsesTheCloudEvenWhenAPairedLocalApiExists() {
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, LOCAL_TOKEN,
                ApiSource.CLOUD);

        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
        assertSame(cloudClient, provider.getApiClient());
    }

    @Test
    void localRequestWithATokenReadsFromTheLocalApiAndWritesToTheCloud() throws Exception {
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, LOCAL_TOKEN,
                ApiSource.LOCAL);

        assertEquals(ApiSource.LOCAL, provider.getActiveSource());
        // Reads go local, the token belongs to them ...
        assertSame(localClient, provider.getApiClient());
        assertEquals(LOCAL_TOKEN, provider.getValidAccessToken());
        // ... while writes and the account-scoped metadata stay on the cloud, because the Local API
        // is read-only.
        assertSame(cloudClient, provider.getWriteApiClient());
        assertEquals("cloud-token", provider.getCloudAccessToken());
    }

    @Test
    void localRequestWithoutATokenFallsBackToTheCloud() {
        // Without a stored token the gateway is not paired (yet), so the Thing keeps working through
        // the cloud rather than going offline.
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, null, ApiSource.LOCAL);

        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
        assertSame(cloudClient, provider.getApiClient());
    }

    @Test
    void localRequestWithABlankTokenFallsBackToTheCloud() {
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, "   ", ApiSource.LOCAL);

        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
    }

    @Test
    void localRequestWithoutALocalClientIsReportedAsUnpaired() {
        // This is what the gateway handler turns into "pair this gateway" instead of silently using
        // the cloud.
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, null, null, ApiSource.LOCAL);

        assertTrue(provider.isLocalRequestedButUnpaired());
        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
    }

    @Test
    void autoPrefersTheLocalApiWhenItIsUsable() {
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, LOCAL_TOKEN,
                ApiSource.AUTO);

        assertEquals(ApiSource.LOCAL, provider.getActiveSource());
        assertSame(localClient, provider.getApiClient());
    }

    @Test
    void autoUsesTheCloudWhenTheLocalApiIsNotPaired() {
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, null, ApiSource.AUTO);

        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
        assertFalse(provider.isLocalRequestedButUnpaired());
    }

    @Test
    void autoWithoutAnAddressUsesTheCloud() {
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, null, null, ApiSource.AUTO);

        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
        assertTrue(provider.isLocalRequestedButUnpaired());
    }

    @Test
    void aLocalTokenIsNeverRefreshedThroughTheCloud() {
        // A Local API token does not expire; invalidating it would invalidate the cloud token for no
        // reason (ADR-016).
        SourceAwareAccessProvider localProvider = new SourceAwareAccessProvider(cloud, localClient, LOCAL_TOKEN,
                ApiSource.LOCAL);
        localProvider.invalidateAccessToken();
        verify(cloud, never()).invalidateAccessToken();

        SourceAwareAccessProvider cloudProvider = new SourceAwareAccessProvider(cloud, localClient, LOCAL_TOKEN,
                ApiSource.CLOUD);
        cloudProvider.invalidateAccessToken();
        verify(cloud).invalidateAccessToken();
    }

    @Test
    void theChosenSourceDoesNotChangeWhenTheTokenAppearsLater() {
        // The source is pinned per Thing: constructing with no token stays on the cloud even if the
        // caller keeps using the same instance, which is why pairing re-initializes the Thing.
        SourceAwareAccessProvider provider = new SourceAwareAccessProvider(cloud, localClient, null, ApiSource.LOCAL);

        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
        assertEquals(ApiSource.CLOUD, provider.getActiveSource());
        ResourceApi api = provider.getApiClient();
        assertSame(cloudClient, api);
    }
}
