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

import java.util.regex.Pattern;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link PathSemantics} describes how one backend addresses a resource of the same Bosch resource
 * tree. The binding's resource paths are the cloud API's paths - the canonical form declared in
 * {@code BoschThermotechnologyBindingConstants.ResourcePaths} - and each constant of this enum maps
 * them onto the shape its own backend expects. See ADR-016 for the evidence behind every mapping.
 *
 * <p>
 * This is deliberately a value object with three small differences - URL prefix, sub-id form and the
 * leaf renames observed between the two APIs - not a strategy object. Everything that is identical
 * between the backends stays out of it, so the mapping remains reviewable.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public enum PathSemantics {

    /**
     * The PointT cloud API. The binding's own resource paths are this API's paths, so every mapping
     * here is the identity.
     */
    CLOUD {
        @Override
        public boolean requiresGatewayId() {
            return true;
        }

        @Override
        public String resourceUrl(String baseUrl, String gatewayId, String path) {
            return baseUrl + "/gateways/" + gatewayId + "/resource/" + normalize(path);
        }

        @Override
        public String gatewayPath(String path) {
            return path;
        }

        @Override
        public String recordingPath(String path) {
            return path;
        }
    },

    /**
     * The gateway's own Local API (K 40 RF / MX400 and siblings, firmware 15.00.01 or newer). It is
     * addressed by host and port, serves one gateway only, and names some leaves differently - see
     * {@link #gatewayPath(String)}.
     */
    LOCAL {
        @Override
        public boolean requiresGatewayId() {
            return false;
        }

        @Override
        public String resourceUrl(String baseUrl, String gatewayId, String path) {
            return baseUrl + "/" + normalize(path);
        }

        @Override
        public String gatewayPath(String path) {
            String translated = path;

            // The canonical constant is "/heatSources/hs1/type" (suggested by the decompiled app's
            // hs{heatSource} template); the Local API calls that leaf "/heatSources/{id}/heatPumpType".
            if (HEAT_SOURCE_TYPE.equals(translated)) {
                translated = "/heatSources/" + HEAT_SOURCE_ID_DEFAULT + "/heatPumpType";
            }

            // A heat source id is a path parameter in the Local API and a path segment in the cloud
            // API, and the canonical paths name the default sub-id "hs1" - which the Local API accepts
            // as well, so nothing has to be rewritten here today. Only a canonical path naming a
            // different heat source would need a substitution, and this is the one place it would go.

            // Heating zones are addressed as "/zones/{zoneId}/heating/..." by the Local API and as
            // ".../heat/..." by the cloud API. The negative lookahead keeps this idempotent, so an
            // already translated path is not turned into "heatinging".
            return ZONE_SEGMENT.matcher(translated).replaceAll("/heating/");
        }

        @Override
        public String recordingPath(String path) {
            // The Local API has no gateway-wide recording aggregate: for plain heat sources it uses
            // the id-less "/recordings/heatSources/emon/*" paths, and for the remaining ones the
            // sub-id form "/recordings/heatSources/hs<id>/emon/*" which starts at hs2 (the Local API
            // deliberately excludes hs1 there). The cloud path in between is "emon/total/*".
            if (path.startsWith("/recordings/heatSources/emon/total/")) {
                return "/recordings/heatSources/emon/" + HEAT_SOURCE_ID_DEFAULT + "/"
                        + path.substring("/recordings/heatSources/emon/total/".length());
            }
            return path;
        }
    };

    private static final String HEAT_SOURCE_TYPE = "/heatSources/hs1/type";
    private static final String HEAT_SOURCE_ID_DEFAULT = "hs1";

    /** Matches the zone "heat" segment without also matching the already correct "heating". */
    private static final Pattern ZONE_SEGMENT = Pattern.compile("/heat/(?!ing)");

    /**
     * @return whether this backend needs the gateway id as part of the resource URL
     */
    public abstract boolean requiresGatewayId();

    /**
     * Builds the absolute URL of one resource.
     *
     * @param baseUrl scheme, host and port of the backend, without a trailing slash
     * @param gatewayId the cloud gateway id; ignored by a backend that does not need it
     * @param path the resource path in the binding's canonical (cloud) form
     */
    public abstract String resourceUrl(String baseUrl, String gatewayId, String path);

    /**
     * Translates a canonical resource path into the leaf names this backend serves.
     *
     * @param path the resource path in the binding's canonical (cloud) form
     * @return the path as this backend spells it
     */
    public abstract String gatewayPath(String path);

    /**
     * Translates a canonical recording path into the sub-id form this backend serves.
     *
     * @param path the recording path in the binding's canonical (cloud) form
     * @return the path as this backend spells it
     */
    public abstract String recordingPath(String path);

    private static String normalize(String path) {
        return path.startsWith("/") ? path.substring(1) : path;
    }
}
