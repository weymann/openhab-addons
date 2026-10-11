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

import java.util.List;
import java.util.Optional;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.openhab.binding.boschthermotechnology.internal.dto.GatewayDto;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;

import com.google.gson.JsonElement;

/**
 * The {@link ResourceApi} is the resource access seam every handler in this binding talks to. It
 * exists because the same Bosch resource tree is served by two different backends - the PointT cloud
 * API ({@link PointTApiClient}) and the gateway's own Local API ({@code LocalApiClient}) - which
 * differ only in URL shape, authentication and (today) write permission, never in the resource
 * envelope: both answer the same {@code {id, type, writeable, value|references|values}} documents
 * that {@link ResourceDto} models.
 *
 * <p>
 * Everything above this interface - {@code ResourcePollingSupport}, the state mappers, the command
 * writers and all nine handlers - is therefore backend-agnostic and unchanged by the choice of
 * source. See ADR-016.
 *
 * <p>
 * The {@code gatewayId} parameter stays in the signatures even though the Local API does not need it:
 * it is the cloud identifier and the Local API client simply ignores it. That keeps the seam a pure
 * extraction of what the binding already called, so no caller has to change.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public interface ResourceApi {

    /**
     * Lists the gateways of the account. Only the cloud API can answer this - a Local API client
     * addresses exactly one gateway and throws instead.
     *
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure
     */
    List<GatewayDto> listGateways(String accessToken) throws PointTApiException;

    /**
     * Reads a single resource of a gateway.
     *
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure
     */
    ResourceDto getResource(String accessToken, String gatewayId, String path) throws PointTApiException;

    /**
     * Reads a single resource, treating HTTP 404 as "this resource does not exist here" rather than
     * a hard failure.
     *
     * @return an empty {@link Optional} if the backend responded with HTTP 404 for this path
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure - callers must not
     *             treat this as "resource absent", only a genuine 404 means that
     */
    Optional<ResourceDto> tryGetResource(String accessToken, String gatewayId, String path) throws PointTApiException;

    /**
     * Lists the ids of a list-style resource ({@code heatingCircuits}, {@code dhwCircuits},
     * {@code solarCircuits}, {@code zones/list}), returning the last path segment of each entry.
     *
     * @return an empty list if the backend responded with HTTP 404 for this path
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure
     */
    List<String> listResourceIds(String accessToken, String gatewayId, String listPath) throws PointTApiException;

    /**
     * Writes a value to a resource.
     *
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure, and on every attempt
     *             against a backend that does not offer writes at all
     */
    void putResource(String accessToken, String gatewayId, String path, JsonElement value) throws PointTApiException;
}
