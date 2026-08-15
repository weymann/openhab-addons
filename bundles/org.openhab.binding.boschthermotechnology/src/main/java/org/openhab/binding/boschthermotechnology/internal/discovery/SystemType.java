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

import org.eclipse.jdt.annotation.NonNullByDefault;

/**
 * The {@link SystemType} of a gateway's heat source, as determined by {@link SystemTypeDetector} -
 * see ADR-010. Used by {@link ChildThingDiscoveryService} to decide whether to propose the
 * boiler-only {@code energy-monitoring} thing-type or the heat-pump-only
 * {@code energy-monitoring-compressor}/{@code energy-monitoring-eheater} thing-types.
 *
 * <p>
 * Hybrid systems and any other value not recognized by {@link SystemTypeDetector} resolve to
 * {@link #UNKNOWN} - a deliberate fail-closed choice (ADR-010) rather than guessing.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public enum SystemType {
    BOILER,
    HEAT_PUMP,
    UNKNOWN
}
