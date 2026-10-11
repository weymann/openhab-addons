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
package org.openhab.binding.boschthermotechnology.internal.config;

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link GatewayConfiguration} class contains the configuration parameters of a single
 * {@code gateway} Thing. A gateway is identified by the id the PointT API assigns to it; this
 * value is filled in automatically by {@code GatewayDiscoveryService} but can also be entered
 * manually if the gateway is added without discovery.
 *
 * <p>
 * Since ADR-016 a gateway can additionally be reached over the local network through its own Local
 * API, which needs its address plus the credentials from the gateway label - and, once, a physical
 * button press on the device. Those parameters are only required when {@link #apiSource} is not
 * {@code CLOUD}.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class GatewayConfiguration {

    /**
     * The gateway id as returned by {@code GET /gateways/} on the PointT API. Required for
     * {@code CLOUD} and {@code AUTO}, and for every write regardless of the source.
     */
    public String gatewayId = "";

    /**
     * Poll interval in seconds for resource reads, matching the 60 s default used by the
     * reference implementation ({@code buderus-reverse.md}, section 1).
     */
    public int refreshInterval = 60;

    /**
     * Where this gateway's resources are read from - {@code CLOUD}, {@code LOCAL} or {@code AUTO}.
     * See {@code SourceAwareAccessProvider.ApiSource} for what each value resolves to, and ADR-016
     * for why the choice is pinned per Thing instead of per request.
     */
    public String apiSource = "CLOUD";

    /**
     * Hostname or IP address of the gateway on the local network, filled in by mDNS discovery.
     * Needed for {@code LOCAL} and {@code AUTO}.
     */
    public String gatewayAddress = "";

    /**
     * The {@code Login} value printed on the gateway label, used once to create a Local API access
     * token. The token is stored afterwards, so this is not needed on every start.
     */
    public String gatewayLogin = "";

    /**
     * The {@code Pass} value printed on the gateway label with all hyphens removed - the gateway
     * rejects the hyphenated form. Used only while pairing, like {@link #gatewayLogin}.
     */
    public String gatewayPassword = "";
}
