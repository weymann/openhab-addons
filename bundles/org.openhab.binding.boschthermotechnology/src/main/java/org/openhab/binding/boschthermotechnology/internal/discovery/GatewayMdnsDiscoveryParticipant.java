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
package org.openhab.binding.boschthermotechnology.internal.discovery;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import javax.jmdns.ServiceInfo;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants;
import org.openhab.core.config.discovery.DiscoveryResult;
import org.openhab.core.config.discovery.DiscoveryResultBuilder;
import org.openhab.core.config.discovery.mdns.MDNSDiscoveryParticipant;
import org.openhab.core.thing.ThingTypeUID;
import org.openhab.core.thing.ThingUID;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The {@link GatewayMdnsDiscoveryParticipant} proposes a {@code gateway} Thing for every K 40 RF /
 * MX400 gateway found on the local network. The gateway advertises the mDNS service
 * {@code _hvac-open-api._tcp.local.} (see the vendor's "K 40 RF API" documentation), which is the only
 * way to learn its address without looking it up in the router - the cloud API knows the gateway's
 * cloud id but not where it lives on the LAN.
 *
 * <p>
 * The proposed result carries the address and preselects the Local API as the source, so adding the
 * discovered Thing is enough to use it. It deliberately contains no credentials: the gateway label
 * values are entered by the user after creation, and pairing still requires the physical button press
 * on the device (ADR-016).
 *
 * <p>
 * One caveat this participant cannot solve: a gateway that is also registered to the account appears
 * twice - once here by LAN address, once from the cloud discovery by cloud id. Those are two Things
 * for one device, because the identifier the cloud uses (the gateway id) is not known before
 * authentication, and the identifier mDNS provides (the service instance name) is not known to the
 * cloud. Pick the one matching your {@code apiSource}; see the README.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@Component
public class GatewayMdnsDiscoveryParticipant implements MDNSDiscoveryParticipant {

    private final Logger logger = LoggerFactory.getLogger(GatewayMdnsDiscoveryParticipant.class);

    /**
     * Hostnames whose address could not be resolved, so the warning is logged once per host instead of
     * on every mDNS refresh.
     */
    private final Set<String> unresolvedHosts = ConcurrentHashMap.newKeySet();

    @Override
    public Set<ThingTypeUID> getSupportedThingTypeUIDs() {
        return Set.of(BoschThermotechnologyBindingConstants.THING_TYPE_GATEWAY);
    }

    @Override
    public String getServiceType() {
        return BoschThermotechnologyBindingConstants.MDNS_SERVICE_TYPE;
    }

    @Override
    public @Nullable DiscoveryResult createResult(ServiceInfo serviceInfo) {
        logger.trace("BOSCH mDNS createResult for {} with addresses {}", serviceInfo.getQualifiedNameMap(),
                serviceInfo.getURLs());
        String instanceName = serviceInfo.getQualifiedNameMap().get(ServiceInfo.Fields.Instance);
        if (instanceName == null) {
            return null;
        }

        String address = resolveAddress(serviceInfo, instanceName);
        if (address == null) {
            return null;
        }
        ThingUID thingUID = getThingUID(serviceInfo);
        if (thingUID == null) {
            return null;
        }

        Map<String, Object> properties = new HashMap<>();
        properties.put(BoschThermotechnologyBindingConstants.CONFIG_GATEWAY_ADDRESS, address);
        // The gateway serving this mDNS service is exactly the one the Local API is for, so preselect
        // it - the user only has to add the label credentials and press the pairing button.
        properties.put(BoschThermotechnologyBindingConstants.CONFIG_API_SOURCE,
                BoschThermotechnologyBindingConstants.API_SOURCE_LOCAL);

        return DiscoveryResultBuilder.create(thingUID)
                .withLabel("Bosch Thermotechnology Gateway (" + instanceName + ")")
                .withRepresentationProperty(BoschThermotechnologyBindingConstants.CONFIG_GATEWAY_ADDRESS)
                .withProperties(properties).build();
    }

    @Override
    public @Nullable ThingUID getThingUID(ServiceInfo serviceInfo) {
        String instanceName = serviceInfo.getQualifiedNameMap().get(ServiceInfo.Fields.Instance);
        if (instanceName == null) {
            return null;
        }
        return new ThingUID(BoschThermotechnologyBindingConstants.THING_TYPE_GATEWAY, sanitize(instanceName));
    }

    /**
     * @return the gateway's IPv4 address, resolving the advertised hostname if mDNS delivered no
     *         address (the same gap the IKEA DIRIGERA participant works around), or {@code null} if
     *         neither worked
     */
    private @Nullable String resolveAddress(ServiceInfo serviceInfo, String instanceName) {
        Inet4Address[] addresses = serviceInfo.getInet4Addresses();
        if (addresses.length > 0) {
            return addresses[0].getHostAddress();
        }

        String domain = serviceInfo.getQualifiedNameMap().get(ServiceInfo.Fields.Domain);
        if (domain == null) {
            return null;
        }
        String hostName = instanceName + "." + domain;
        try {
            InetAddress resolved = InetAddress.getByName(hostName);
            return resolved.getHostAddress();
        } catch (Exception e) {
            if (unresolvedHosts.add(hostName)) {
                logger.warn("BOSCH mDNS failed to resolve an address for {}: {}", hostName, e.getMessage());
            }
            return null;
        }
    }

    /**
     * @return the instance name reduced to the characters a Thing id may contain
     */
    private static String sanitize(String instanceName) {
        return instanceName.replaceAll("[^A-Za-z0-9_-]", "-");
    }
}
