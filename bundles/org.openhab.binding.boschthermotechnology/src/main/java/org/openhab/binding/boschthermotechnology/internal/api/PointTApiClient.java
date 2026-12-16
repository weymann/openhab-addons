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

import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.POINTT_API_BASE_URL;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.ContentResponse;
import org.eclipse.jetty.client.HttpClient;
import org.eclipse.jetty.client.Request;
import org.eclipse.jetty.client.StringRequestContent;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpMethod;
import org.eclipse.jetty.http.HttpStatus;
import org.openhab.binding.boschthermotechnology.internal.dto.GatewayDto;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceDto;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceListEntryDto;
import org.openhab.binding.boschthermotechnology.internal.dto.ResourceReferenceListDto;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

/**
 * The {@link PointTApiClient} talks to the Bosch Thermotechnology PointT REST API
 * ({@code pointt-api.bosch-thermotechnology.com}). It treats the API generically as a
 * resource-path tree, matching the design of the reference implementation analyzed in
 * {@code buderus-reverse.md}.
 *
 * <p>
 * Since ADR-016 this class is the <b>cloud</b> implementation of {@link ResourceApi} - the resource
 * access seam the whole binding talks to, so that the gateway's own Local API can serve the same
 * channels. The binding's resource paths are this API's paths (see {@link PathSemantics#CLOUD}), so
 * its URL shaping lives there and this class owns only HTTP, parsing and error classification.
 *
 * <p>
 * The access token is passed in per call rather than held as state here, because token
 * lifecycle (refresh, persistence) is owned by {@code AccountBridgeHandler} via openHAB core's
 * {@code OAuthClientService} - this class has a single responsibility: turn resource paths into
 * HTTP calls.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class PointTApiClient implements ResourceApi {

    private static final int REQUEST_TIMEOUT_SECONDS = 10;

    private final Logger logger = LoggerFactory.getLogger(PointTApiClient.class);
    private final HttpClient httpClient;
    private final Gson gson;

    public PointTApiClient(HttpClient httpClient, Gson gson) {
        this.httpClient = httpClient;
        this.gson = gson;
    }

    /**
     * Lists all gateways associated with the account behind the given access token.
     *
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure
     */
    @Override
    public List<GatewayDto> listGateways(String accessToken) throws PointTApiException {
        String body = get(accessToken, POINTT_API_BASE_URL + "/gateways/");
        try {
            List<GatewayDto> gateways = gson.fromJson(body, new TypeToken<List<GatewayDto>>() {
            }.getType());
            return gateways == null ? List.of() : List.copyOf(gateways);
        } catch (JsonSyntaxException e) {
            throw new PointTApiException("Could not parse gateway list response", e);
        }
    }

    /**
     * Reads a single resource of a gateway.
     *
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure
     */
    @Override
    public ResourceDto getResource(String accessToken, String gatewayId, String path) throws PointTApiException {
        String body = get(accessToken, resourceUrl(gatewayId, path));
        try {
            ResourceDto resource = gson.fromJson(body, ResourceDto.class);
            if (resource == null) {
                throw new PointTApiException("Empty resource response for path " + path);
            }
            if (resource.value == null && resource.references == null) {
                // Diagnostics (ADR-011): some resources answer HTTP 200 without a "value" field
                // (observed for outdoor_t1 and awayMode/enabled on a heat pump). Log the raw body so
                // the real envelope shape can be analyzed without enabling TRACE first.
                logger.debug("Resource {} on gateway {} answered without a 'value' (id={}, type={}, writeable={}), "
                        + "raw body={}", path, gatewayId, resource.id, resource.type, resource.writeable, body);
            }
            return resource;
        } catch (JsonSyntaxException e) {
            throw new PointTApiException("Could not parse resource response for path " + path, e);
        }
    }

    /**
     * Reads a single resource, treating HTTP 404 as "does not exist" rather than a hard failure.
     * Used by {@code ChildThingDiscoveryService} to probe for resources that have no list
     * endpoint (pool, ventilation zone, AC unit, water softener - see ADR-006).
     *
     * @return an empty {@link Optional} if the gateway responded with HTTP 404 for this path
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure - callers must not
     *             treat this as "resource absent", only a genuine 404 means that
     */
    @Override
    public Optional<ResourceDto> tryGetResource(String accessToken, String gatewayId, String path)
            throws PointTApiException {
        try {
            return Optional.of(getResource(accessToken, gatewayId, path));
        } catch (PointTApiException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND_404) {
                logger.debug("Resource {} not present on gateway {} (HTTP 404)", path, gatewayId);
                return Optional.empty();
            }
            throw e;
        }
    }

    /**
     * Lists the ids of a list-style resource ({@code heatingCircuits}, {@code dhwCircuits},
     * {@code solarCircuits}, {@code zones/list}). These are {@code type: "refEnum"} resources -
     * the response body is a single object with a {@code references} array, not a bare JSON array
     * - see {@link ResourceReferenceListDto}/{@link ResourceListEntryDto}. Each reference's
     * {@code id} is a full resource path (e.g. {@code /heatingCircuits/hc1}); only the last path
     * segment (e.g. {@code hc1}) is returned.
     *
     * @return the discovered ids, or an empty list if the gateway responded with HTTP 404 for this
     *         path (list-style resources that genuinely do not apply to this gateway)
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure
     */
    @Override
    public List<String> listResourceIds(String accessToken, String gatewayId, String listPath)
            throws PointTApiException {
        String url = resourceUrl(gatewayId, listPath);
        String body;
        try {
            body = get(accessToken, url);
        } catch (PointTApiException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND_404) {
                logger.debug("List resource {} not present on gateway {} (HTTP 404)", listPath, gatewayId);
                return List.of();
            }
            throw e;
        }

        try {
            ResourceReferenceListDto resource = gson.fromJson(body, ResourceReferenceListDto.class);
            List<ResourceListEntryDto> references = resource == null ? null : resource.references;
            if (references == null) {
                return List.of();
            }
            List<String> ids = new java.util.ArrayList<>();
            for (ResourceListEntryDto entry : references) {
                String leafId = lastPathSegment(entry.id);
                if (leafId != null && !leafId.isBlank()) {
                    ids.add(leafId);
                }
            }
            return List.copyOf(ids);
        } catch (JsonSyntaxException e) {
            throw new PointTApiException("Could not parse list response for path " + listPath, e);
        }
    }

    /**
     * @return the last {@code /}-separated segment of {@code path} (e.g. {@code hc1} for
     *         {@code /heatingCircuits/hc1}), or {@code path} unchanged if it contains no
     *         {@code /}, or {@code null} if {@code path} is {@code null}
     */
    private static @Nullable String lastPathSegment(@Nullable String path) {
        if (path == null) {
            return null;
        }
        int lastSlash = path.lastIndexOf('/');
        return lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
    }

    /**
     * Writes a single resource of a gateway. Mirrors {@code BuderusPointTClient.set_resource_value()}:
     * first attempts the short {@code {"value": ...}} payload, and falls back to sending the full
     * resource object ({@code id}, {@code type}, {@code writeable}, {@code value}) if that is rejected.
     *
     * @throws PointTAuthException if the token is rejected (HTTP 401) - see ADR-009
     * @throws PointTApiException on any other communication or parsing failure, including when both
     *             payload variants are rejected
     */
    @Override
    public void putResource(String accessToken, String gatewayId, String path, JsonElement value)
            throws PointTApiException {
        String url = resourceUrl(gatewayId, path);
        String shortPayload = gson.toJson(new ShortValuePayload(value));
        try {
            put(accessToken, url, shortPayload);
            logger.debug("PUT {} accepted with short payload {}", path, shortPayload);
            return;
        } catch (PointTAuthException e) {
            throw e;
        } catch (PointTApiException e) {
            logger.debug("Short value payload {} rejected for {} (HTTP {}), retrying with full resource object: {}",
                    shortPayload, path, e.getHttpStatus(), e.getMessage());
        }

        ResourceDto currentResource = getResource(accessToken, gatewayId, path);
        currentResource.value = value;
        String fullPayload = gson.toJson(currentResource);
        put(accessToken, url, fullPayload);
        logger.debug("PUT {} accepted with full payload {}", path, fullPayload);
    }

    private String resourceUrl(String gatewayId, String path) {
        return PathSemantics.CLOUD.resourceUrl(POINTT_API_BASE_URL, gatewayId, path);
    }

    private String get(String accessToken, String url) throws PointTApiException {
        logger.trace("--> GET {}", url);
        Request request = httpClient.newRequest(url).method(HttpMethod.GET)
                .headers(headers -> headers.put(HttpHeader.AUTHORIZATION, "Bearer " + accessToken))
                .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return send(request);
    }

    private void put(String accessToken, String url, String jsonBody) throws PointTApiException {
        logger.trace("--> PUT {} body={}", url, jsonBody);
        Request request = httpClient.newRequest(url).method(HttpMethod.PUT)
                .headers(headers -> headers.put(HttpHeader.AUTHORIZATION, "Bearer " + accessToken))
                .body(new StringRequestContent("application/json", jsonBody, java.nio.charset.StandardCharsets.UTF_8))
                .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        send(request);
    }

    /**
     * Sends the request and returns the response body. Every call is logged at TRACE level - both
     * the outgoing request (method + URL, and body for writes) in {@link #get} / {@link #put}, and
     * the resulting status/body here - deliberately verbose for first-version debugging of resource
     * paths and value shapes against real gateways (see the TODOs on several channel types in
     * {@code thing-types.xml}). The {@code Authorization} header itself is never logged.
     */
    private String send(Request request) throws PointTApiException {
        ContentResponse response;
        try {
            response = request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PointTApiException("Request to " + request.getURI() + " was interrupted", e);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException e) {
            throw new PointTApiException("Request to " + request.getURI() + " failed", e);
        }

        int status = response.getStatus();
        String body = response.getContentAsString();
        logger.trace("<-- {} {} HTTP {} body={}", request.getMethod(), request.getURI(), status, body);

        // ADR-009: only HTTP 401 means the access token itself was rejected. A 403 is treated as a
        // resource-specific failure (e.g. a permission/scope gap for one particular resource, as
        // observed live for energy-monitoring's recordings/heatSources/actualCHPower) and falls
        // through to the generic non-2xx handling below instead - it must not invalidate a token
        // that may well still be valid for every other call.
        if (status == HttpStatus.UNAUTHORIZED_401) {
            throw new PointTAuthException("PointT API rejected the access token (HTTP " + status + ")");
        }
        if (!HttpStatus.isSuccess(status)) {
            throw new PointTApiException("PointT API request to " + request.getURI() + " failed with HTTP " + status,
                    status);
        }
        return body;
    }

    /**
     * Minimal payload shape for the first write attempt: {@code {"value": ...}}. Not a public API
     * type, DTO-style, exempt from {@code @NonNullByDefault}.
     */
    private static final class ShortValuePayload {
        @SuppressWarnings("unused")
        private final JsonElement value;

        ShortValuePayload(JsonElement value) {
            this.value = value;
        }
    }
}
