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

import java.util.function.Function;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.openhab.core.types.Command;
import org.openhab.core.types.State;

import com.google.gson.JsonElement;

/**
 * The {@link ChannelResourceBinding} declaratively ties one channel id to one PointT resource
 * path, a reader that turns the resource's {@link ResourceValue} (its gateway-declared type and
 * unit together with its raw JSON value - see ADR-008 and ADR-014) into a channel {@link State},
 * and - for writable channels - a writer that turns an incoming {@link Command} back into the raw
 * JSON value to {@code PUT}. This is the declarative input {@code ResourcePollingSupport} is driven
 * by - see ADR-006.
 *
 * <p>
 * {@code optional} declares that this resource may legitimately be absent from the gateway in a
 * given poll cycle: {@code dhwCircuits/{id}/charge} and {@code heatingCircuits/{id}/boostMode} exist
 * whether or not their process runs, but {@code heatingCircuits/{id}/boostRemainingTime} only exists
 * while the boost runs and answers HTTP 404 otherwise (ADR-014). An optional resource keeps being
 * polled after a 404; a non-optional one that answers 404 repeatedly is treated as unsupported by
 * this gateway and dropped from the poll loop.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public record ChannelResourceBinding(String channelId, String resourcePath, Function<ResourceValue, State> stateReader,
        @Nullable Function<Command, JsonElement> commandWriter, boolean optional) {

    public static ChannelResourceBinding readOnly(String channelId, String resourcePath,
            Function<ResourceValue, State> stateReader) {
        return new ChannelResourceBinding(channelId, resourcePath, stateReader, null, false);
    }

    public static ChannelResourceBinding readWrite(String channelId, String resourcePath,
            Function<ResourceValue, State> stateReader, Function<Command, JsonElement> commandWriter) {
        return new ChannelResourceBinding(channelId, resourcePath, stateReader, commandWriter, false);
    }

    /**
     * @return a copy of this binding marked as optionally absent - see the class Javadoc
     */
    public ChannelResourceBinding asOptional() {
        return new ChannelResourceBinding(channelId, resourcePath, stateReader, commandWriter, true);
    }

    public boolean isWriteable() {
        return commandWriter != null;
    }
}
