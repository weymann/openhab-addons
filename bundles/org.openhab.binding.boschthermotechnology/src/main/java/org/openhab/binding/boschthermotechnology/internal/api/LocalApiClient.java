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

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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

/**
 * The {@link LocalApiClient} talks to the gateway's own Local API (the "K 40 RF Local API", which the
 * Buderus MX400 shares - it is one hardware platform under several brand names). It is the second
 * implementation of {@link ResourceApi} next to the cloud {@link PointTApiClient}; both serve the
 * same resource tree, so every channel this binding offers is addressable through either one. See
 * ADR-016.
 *
 * <p>
 * Differences to the cloud API this class encapsulates:
 * <ul>
 * <li>two HTTPS ports - <b>9442</b> for token creation and <b>9443</b> for resources; both are
 * derived from a single configured gateway address,</li>
 * <li>a different authentication: gateway label credentials plus a physical button press, exchanged
 * for a bearer token that <b>never expires</b>, so there is no refresh and no expiry bookkeeping,</li>
 * <li>the gateway is addressed by host, never by a cloud gateway id - the {@code gatewayId} parameter
 * of {@link ResourceApi} is ignored,</li>
 * <li>the API is <b>read-only</b> today, so {@link #putResource} always fails; the caller decides the
 * fallback, and for this binding writes stay on the cloud (see ADR-016),</li>
 * <li>a token request answers HTTP {@code 412 physical_proximity_unproven} while the pairing button
 * has not been pressed yet - see {@link #isPhysicalProximityMissing(PointTApiException)}. That is an
 * expected state during pairing, not an error.</li>
 * </ul>
 *
 * <p>
 * TLS: the gateway presents a certificate carrying a device identifier instead of its hostname or IP
 * address, so hostname verification cannot succeed even with a trusted certificate. The vendor
 * documentation therefore instructs clients to skip certificate verification. The
 * {@link HttpClient} handed to this class is expected to be configured accordingly (see
 * {@code BoschThermotechnologyHandlerFactory}); it is used for gateway traffic only, the cloud keeps
 * using the verifying shared client. See ADR-016 for the security rationale.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class LocalApiClient implements ResourceApi {

    private static final int REQUEST_TIMEOUT_SECONDS = 10;

    /** Port that creates, lists and revokes access tokens. */
    private static final int AUTH_PORT = 9442;

    /** Port that serves the resources. */
    private static final int RESOURCE_PORT = 9443;

    /** The scope the gateway grants: read-only. */
    public static final String REQUIRED_SCOPE = "open_api.read";

    private final Logger logger = LoggerFactory.getLogger(LocalApiClient.class);
    private final HttpClient httpClient;
    private final Gson gson;
    private final PathSemantics pathSemantics = PathSemantics.LOCAL;

    /**
     * Scheme, host and port of the resource endpoint, without a trailing slash - e.g.
     * {@code https://192.0.2.10:9443}.
     */
    private final String resourceBaseUrl;

    /** Scheme, host and port of the token endpoint - e.g. {@code https://192.0.2.10:9442}. */
    private final String authBaseUrl;

    /**
     * @param httpClient the client to use - the caller owns its lifecycle and its TLS configuration
     * @param gson the shared Gson instance
     * @param gatewayAddress hostname or IP address of the gateway, as discovered through mDNS or
     *            entered manually; any scheme, port or trailing slash is ignored
     */
    public LocalApiClient(HttpClient httpClient, Gson gson, String gatewayAddress) {
        this.httpClient = httpClient;
        this.gson = gson;

        String host = hostOf(gatewayAddress);
        this.resourceBaseUrl = "https://" + host + ":" + RESOURCE_PORT;
        this.authBaseUrl = "https://" + host + ":" + AUTH_PORT;
    }

    /**
     * @return the address this client talks to, e.g. {@code https://192.0.2.10:9443}
     */
    public String getResourceBaseUrl() {
        return resourceBaseUrl;
    }

    /**
     * Creates an access token for this gateway.
     *
     * <p>
     * The gateway only accepts the request within a few minutes after the WLAN and Wireless buttons
     * have been pressed simultaneously on the device - there is (deliberately) no way to prove that
     * from software, so this call is expected to fail with HTTP 412 until somebody presses them. The
     * returned token does not expire.
     *
     * @param gatewayLogin the {@code Login} value printed on the gateway label
     * @param gatewayPassword the {@code Pass} value printed on the gateway label, with all hyphens
     *            removed (the gateway rejects the hyphenated form)
     * @param clientName a name identifying this openHAB instance in the gateway's token list
     * @return the access token
     * @throws PointTAuthException if the gateway rejects the credentials (HTTP 400 {@code
     *             invalid_grant} or HTTP 401)
     * @throws PointTApiException on any other failure - notably HTTP 412 while pairing has not been
     *             confirmed on the device, see {@link #isPhysicalProximityMissing(PointTApiException)}
     */
    public String createAccessToken(String gatewayLogin, String gatewayPassword, String clientName)
            throws PointTApiException {
        String url = authBaseUrl + "/auth/token";
        String form = toForm(Map.of("grant_type", "password", "username", gatewayLogin, "password", gatewayPassword,
                "client_name", clientName));

        // The form carries the gateway password - it is never logged, matching SingleKeyIdAuthClient's
        // treatment of credentials.
        logger.trace("--> POST {} grant_type=password client_name={}", url, clientName);
        ContentResponse response;
        try {
            response = httpClient.newRequest(url).method(HttpMethod.POST)
                    .body(new StringRequestContent("application/x-www-form-urlencoded", form, StandardCharsets.UTF_8))
                    .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS).send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PointTApiException("Token request to the gateway was interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new PointTApiException("Token request to " + url + " failed", e);
        }

        int status = response.getStatus();
        String body = response.getContentAsString();
        logger.trace("<-- POST {} HTTP {} (body withheld - contains the access token)", url, status);

        if (status == HttpStatus.BAD_REQUEST_400 || status == HttpStatus.UNAUTHORIZED_401) {
            throw new PointTAuthException("The gateway rejected the credentials (HTTP " + status + ")");
        }
        if (!HttpStatus.isSuccess(status)) {
            throw new PointTApiException("Token request to " + url + " failed with HTTP " + status, status);
        }

        try {
            LocalTokenDto token = gson.fromJson(body, LocalTokenDto.class);
            String accessToken = token == null ? null : token.accessToken;
            if (accessToken == null || accessToken.isBlank()) {
                throw new PointTApiException("The gateway answered without an access token");
            }
            return accessToken;
        } catch (JsonSyntaxException e) {
            throw new PointTApiException("Could not parse the gateway's token response", e);
        }
    }

    /**
     * @return whether the failure means "pairing has not been confirmed on the device yet" - HTTP
     *         412 {@code physical_proximity_unproven}. This is the normal answer while waiting for
     *         the button press, so a caller polling for it must keep waiting instead of treating it
     *         as an error.
     */
    public static boolean isPhysicalProximityMissing(PointTApiException e) {
        return e.getHttpStatus() == HttpStatus.PRECONDITION_FAILED_412;
    }

    @Override
    public List<GatewayDto> listGateways(String accessToken) throws PointTApiException {
        // A gateway's Local API serves exactly one gateway and has no account concept, so there is
        // nothing to list. Discovery of gateways stays a cloud feature (see ADR-016).
        throw new PointTApiException("The Local API does not list gateways - it serves exactly one");
    }

    @Override
    public ResourceDto getResource(String accessToken, String gatewayId, String path) throws PointTApiException {
        String url = resourceUrl(gatewayId, path);
        String body = get(accessToken, url);
        try {
            ResourceDto resource = gson.fromJson(body, ResourceDto.class);
            if (resource == null) {
                throw new PointTApiException("Empty resource response for path " + path);
            }
            return resource;
        } catch (JsonSyntaxException e) {
            throw new PointTApiException("Could not parse resource response for path " + path, e);
        }
    }

    @Override
    public Optional<ResourceDto> tryGetResource(String accessToken, String gatewayId, String path)
            throws PointTApiException {
        try {
            return Optional.of(getResource(accessToken, gatewayId, path));
        } catch (PointTApiException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND_404) {
                logger.debug("Resource {} not present on the local gateway (HTTP 404)", path);
                return Optional.empty();
            }
            throw e;
        }
    }

    @Override
    public List<String> listResourceIds(String accessToken, String gatewayId, String listPath)
            throws PointTApiException {
        String url = resourceUrl(gatewayId, listPath);
        String body;
        try {
            body = get(accessToken, url);
        } catch (PointTApiException e) {
            if (e.getHttpStatus() == HttpStatus.NOT_FOUND_404) {
                logger.debug("List resource {} not present on the local gateway (HTTP 404)", listPath);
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
            List<String> ids = new ArrayList<>();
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

    @Override
    public void putResource(String accessToken, String gatewayId, String path, JsonElement value)
            throws PointTApiException {
        // "For now, the API provides read-only access" (K 40 RF Local API documentation). Failing
        // loudly here rather than silently ignoring the write keeps the caller in charge of the
        // fallback, which for this binding is the cloud (ADR-016).
        throw new PointTApiException("The Local API is read-only; writes are not supported for " + path);
    }

    private String resourceUrl(String gatewayId, String path) {
        return pathSemantics.resourceUrl(resourceBaseUrl, gatewayId, pathSemantics.gatewayPath(path));
    }

    private String get(String accessToken, String url) throws PointTApiException {
        logger.trace("--> GET {}", url);
        Request request = httpClient.newRequest(url).method(HttpMethod.GET)
                .headers(headers -> headers.put(HttpHeader.AUTHORIZATION, "Bearer " + accessToken))
                .timeout(REQUEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        return send(request);
    }

    /**
     * Sends the request and returns the response body, classifying the status the same way the cloud
     * client does (ADR-009): only HTTP 401 is an access-token rejection, everything else -
     * including 403 and the pairing-related 412 - is a plain API failure carrying its status.
     */
    private String send(Request request) throws PointTApiException {
        ContentResponse response;
        try {
            response = request.send();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PointTApiException("Request to " + request.getURI() + " was interrupted", e);
        } catch (TimeoutException | ExecutionException e) {
            throw new PointTApiException("Request to " + request.getURI() + " failed", e);
        }

        int status = response.getStatus();
        String body = response.getContentAsString();
        logger.trace("<-- {} {} HTTP {} body={}", request.getMethod(), request.getURI(), status, body);

        if (status == HttpStatus.UNAUTHORIZED_401) {
            throw new PointTAuthException("The gateway rejected the access token (HTTP " + status + ")");
        }
        if (!HttpStatus.isSuccess(status)) {
            throw new PointTApiException("Local API request to " + request.getURI() + " failed with HTTP " + status,
                    status);
        }
        return body;
    }

    private static @Nullable String lastPathSegment(@Nullable String path) {
        if (path == null) {
            return null;
        }
        int lastSlash = path.lastIndexOf('/');
        return lastSlash >= 0 ? path.substring(lastSlash + 1) : path;
    }

    /**
     * Reduces a user-supplied gateway address to the host or IP literal the two port URLs are built
     * from. Accepts a bare address (what mDNS delivers and what the configuration asks for) and
     * tolerates a pasted URL or an accidentally included port. An IPv6 literal is kept in brackets,
     * since the port is appended after it.
     */
    private static String hostOf(String gatewayAddress) {
        String host = gatewayAddress.trim();

        int schemeEnd = host.indexOf("://");
        if (schemeEnd >= 0) {
            host = host.substring(schemeEnd + "://".length());
        }
        // Drop a path, query or fragment if the user pasted a full URL.
        for (char delimiter : new char[] { '/', '?', '#' }) {
            int index = host.indexOf(delimiter);
            if (index >= 0) {
                host = host.substring(0, index);
            }
        }
        if (host.isEmpty()) {
            return host;
        }

        if (host.charAt(0) == '[') {
            // IPv6 literal: everything up to the closing bracket is the host, anything after it is a
            // port that has to go.
            int closingBracket = host.indexOf(']');
            return closingBracket >= 0 ? host.substring(0, closingBracket + 1) : host;
        }

        int colon = host.indexOf(':');
        if (colon >= 0) {
            String port = host.substring(colon + 1);
            if (!port.isEmpty() && port.chars().allMatch(Character::isDigit)) {
                return host.substring(0, colon);
            }
        }
        return host;
    }

    private static String toForm(Map<String, String> params) {
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : params.entrySet()) {
            if (!builder.isEmpty()) {
                builder.append('&');
            }
            builder.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8)).append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return builder.toString();
    }

    /**
     * The gateway's token response: {@code {"access_token": "...", "token_type": "Bearer", "scope":
     * "open_api.read"}}. DTO-style, exempt from {@code @NonNullByDefault}.
     */
    private static final class LocalTokenDto {
        @SuppressWarnings("unused")
        private @Nullable String accessToken;
    }
}
