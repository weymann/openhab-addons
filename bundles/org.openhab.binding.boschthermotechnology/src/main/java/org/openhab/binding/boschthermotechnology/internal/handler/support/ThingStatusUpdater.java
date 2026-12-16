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
package org.openhab.binding.boschthermotechnology.internal.handler.support;

import java.util.function.BiConsumer;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;

/**
 * Functional interface for reporting a thing status. A handler passes
 * {@code ThingStatusUpdater.of(this::updateStatus, this::updateStatus)}, built from its own
 * (inherited, protected) {@code updateStatus} methods - legal because the method references are
 * formed from within the handler's own class body, which has access to the protected members - so
 * {@code ResourcePollingSupport} can report status changes without depending on
 * {@code BaseThingHandler}/{@code BaseBridgeHandler} directly. See ADR-006.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
@FunctionalInterface
public interface ThingStatusUpdater {

    void updateStatus(ThingStatus status, ThingStatusDetail statusDetail, @Nullable String description);

    /**
     * Creates an updater for the openHAB 5.3 status API, in which the status is either set without
     * a detail or derived from the detail. A {@link ThingStatusDetail#NONE} detail sets the status
     * as given, any other detail sets the status that the core derives from it.
     *
     * @param statusUpdater sets a status without detail, e.g. {@code this::updateStatus}
     * @param detailUpdater sets a status derived from a detail, e.g. {@code this::updateStatus}
     * @return an updater that forwards to the matching method
     */
    static ThingStatusUpdater of(BiConsumer<ThingStatus, @Nullable String> statusUpdater,
            BiConsumer<ThingStatusDetail, @Nullable String> detailUpdater) {
        return (status, statusDetail, description) -> {
            if (statusDetail == ThingStatusDetail.NONE) {
                statusUpdater.accept(status, description);
            } else {
                detailUpdater.accept(statusDetail, description);
            }
        };
    }
}
