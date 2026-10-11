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

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.boschthermotechnology.internal.api.LocalApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.api.PointTAuthException;
import org.openhab.binding.boschthermotechnology.internal.api.ResourceApi;

/**
 * The {@link SourceAwareAccessProvider} decides whether a {@code gateway} Thing and its children read
 * their resources from the PointT cloud API or from the gateway's own Local API. It is the single
 * place where that choice is made, so neither {@code ResourcePollingSupport} nor any handler needs to
 * know that two backends exist. See ADR-016.
 *
 * <p>
 * The source is pinned <b>per Thing</b>, never per request: both backends describe the same resource
 * tree but not byte-identically (the cloud reports a time unit of {@code hours} where the Local API
 * documents {@code mins} for the same value), so switching source mid-flight could make a channel
 * jump between two representations of one quantity. A Thing therefore stays on the source resolved at
 * initialization until it is re-initialized.
 *
 * <table>
 * <caption>Resolving the source</caption>
 * <tr>
 * <td>{@code CLOUD}</td>
 * <td>always the cloud - the default, identical to the behaviour before
 * ADR-016</td>
 * </tr>
 * <tr>
 * <td>{@code LOCAL}</td>
 * <td>the Local API, which requires a stored gateway token; without one the
 * Thing reports a configuration error telling the user to pair</td>
 * </tr>
 * <tr>
 * <td>{@code AUTO}</td>
 * <td>the Local API if it is reachable <i>and</i> a token exists, otherwise
 * the cloud - decided once, when the Thing starts</td>
 * </tr>
 * </table>
 *
 * <p>
 * Writes are deliberately excluded: the Local API is read-only today, so {@link #getWriteApiClient}
 * always returns the cloud client. The {@link #getValidAccessToken()} of this provider belongs to
 * {@link #getApiClient()}; a caller writing through {@link #getWriteApiClient()} must use
 * {@link #getCloudAccessToken()} for the matching token.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class SourceAwareAccessProvider implements PointTAccessProvider {

    /**
     * Where a Thing reads its resources from - see the class Javadoc.
     */
    public enum ApiSource {
        CLOUD,
        LOCAL,
        AUTO
    }

    private final PointTAccessProvider cloud;
    private final @Nullable LocalApiClient localApiClient;
    private final @Nullable String localToken;

    private ApiSource activeSource;

    /**
     * @param cloud the account-scoped cloud access, also used for every write and for the static
     *            gateway metadata
     * @param localApiClient the Local API client, or {@code null} if the Local API is not configured
     *            for this gateway (no address or no token)
     * @param localToken the stored Local API token, or {@code null} if this gateway is not paired yet
     * @param requestedSource what the user configured
     */
    public SourceAwareAccessProvider(PointTAccessProvider cloud, @Nullable LocalApiClient localApiClient,
            @Nullable String localToken, ApiSource requestedSource) {
        this.cloud = cloud;
        this.localApiClient = localApiClient;
        this.localToken = localToken;

        boolean localUsable = localApiClient != null && localToken != null && !localToken.isBlank();
        this.activeSource = switch (requestedSource) {
            case CLOUD -> ApiSource.CLOUD;
            case LOCAL, AUTO -> localUsable ? ApiSource.LOCAL : ApiSource.CLOUD;
        };
    }

    /**
     * @return the source this provider actually reads from, which is {@code CLOUD} whenever the
     *         configured local source was not usable
     */
    public ApiSource getActiveSource() {
        return activeSource;
    }

    /**
     * @return whether the Local API was requested but is not usable yet - the caller turns this into
     *         a Thing status telling the user to start pairing
     */
    public boolean isLocalRequestedButUnpaired() {
        return localApiClient == null;
    }

    @Override
    public ResourceApi getApiClient() {
        if (activeSource == ApiSource.LOCAL) {
            LocalApiClient local = localApiClient;
            if (local != null) {
                return local;
            }
        }
        return cloud.getApiClient();
    }

    @Override
    public String getValidAccessToken() throws PointTAuthException, PointTApiException {
        if (activeSource == ApiSource.LOCAL) {
            String token = localToken;
            if (token != null && !token.isBlank()) {
                return token;
            }
        }
        return cloud.getValidAccessToken();
    }

    @Override
    public void invalidateAccessToken() {
        // Only the cloud token has a refresh cycle; a Local API token never expires, so a rejected one
        // is handled by requiring a new pairing rather than by refreshing (see ADR-016).
        if (activeSource == ApiSource.CLOUD) {
            cloud.invalidateAccessToken();
        }
    }

    /**
     * @return the cloud client, for callers that must bypass the chosen read source - writes and the
     *         static gateway metadata are cloud-only
     */
    public ResourceApi getWriteApiClient() {
        return cloud.getApiClient();
    }

    /**
     * @return a valid cloud access token, to be used together with {@link #getWriteApiClient()}
     */
    public String getCloudAccessToken() throws PointTAuthException, PointTApiException {
        return cloud.getValidAccessToken();
    }
}
