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

import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.API_SOURCE_AUTO;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.API_SOURCE_LOCAL;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_LOCAL_API_PAIRING;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_LOCAL_API_STATUS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_NOTIFICATIONS_ACTIVE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_SYSTEM_AWAY_MODE_ENABLED;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_SYSTEM_HOLIDAY_MODE_ACTIVE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_SYSTEM_OUTDOOR_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_SYSTEM_SEASON_OPTIMIZER_MODE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.CHANNEL_SYSTEM_SILENT_MODE_ENABLED;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.LOCAL_API_CLIENT_NAME;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.PROPERTY_FIRMWARE_VERSION;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.PROPERTY_HARDWARE_VERSION;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.PROPERTY_SERIAL_ID;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.AWAY_MODE_ENABLED;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.GATEWAY_FIRMWARE_VERSION;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.GATEWAY_HARDWARE_VERSION;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.GATEWAY_SERIAL_ID;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.HOLIDAY_MODE_ACTIVE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.NOTIFICATIONS;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.OUTDOOR_TEMPERATURE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.SEASON_OPTIMIZER_MODE;
import static org.openhab.binding.boschthermotechnology.internal.BoschThermotechnologyBindingConstants.ResourcePaths.SILENT_MODE_ENABLED;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

import org.eclipse.jdt.annotation.NonNullByDefault;
import org.eclipse.jdt.annotation.Nullable;
import org.eclipse.jetty.client.HttpClient;
import org.openhab.binding.boschthermotechnology.internal.api.LocalApiClient;
import org.openhab.binding.boschthermotechnology.internal.api.PointTApiException;
import org.openhab.binding.boschthermotechnology.internal.api.PointTAuthException;
import org.openhab.binding.boschthermotechnology.internal.api.ResourceApi;
import org.openhab.binding.boschthermotechnology.internal.config.GatewayConfiguration;
import org.openhab.binding.boschthermotechnology.internal.handler.SourceAwareAccessProvider.ApiSource;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ChannelResourceBinding;
import org.openhab.binding.boschthermotechnology.internal.handler.support.CommandWriters;
import org.openhab.binding.boschthermotechnology.internal.handler.support.OptionMapping;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ResourcePollingSupport;
import org.openhab.binding.boschthermotechnology.internal.handler.support.StateMappers;
import org.openhab.binding.boschthermotechnology.internal.handler.support.ThingStatusUpdater;
import org.openhab.core.library.types.OnOffType;
import org.openhab.core.library.types.StringType;
import org.openhab.core.storage.Storage;
import org.openhab.core.thing.Bridge;
import org.openhab.core.thing.ChannelUID;
import org.openhab.core.thing.ThingStatus;
import org.openhab.core.thing.ThingStatusDetail;
import org.openhab.core.thing.binding.BaseBridgeHandler;
import org.openhab.core.types.Command;
import org.openhab.core.types.RefreshType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.Gson;
import com.google.gson.JsonElement;

/**
 * The {@link GatewayHandler} represents a single Bosch/Buderus gateway (one entry from
 * {@code GET /gateways/}). Since ADR-005/ADR-006 it is a bridge: it only owns channels that
 * genuinely belong to the physical box itself (outdoor temperature, away mode, silent mode,
 * season optimizer, active holiday mode, notifications), and acts as the discovery parent for the
 * eight sibling child thing-types (heat pump, PV, pool, ventilation zone, zone thermostats, energy
 * monitoring, AC unit, water softener) that used to be bundled into this one Thing's fixed channel
 * set.
 *
 * <p>
 * Static gateway metadata (serial id, firmware/hardware version) is exposed as Thing properties,
 * never as channels, and is refreshed on its own daily schedule - independent of the regular data
 * poll - since it changes at most on a firmware update, not every {@code refreshInterval}. Several
 * channels are exposed as raw String channels because their exact value shape has not yet been
 * confirmed against a live gateway - see the corresponding channel-type TODOs in
 * {@code thing-types.xml}.
 *
 * <p>
 * Implements {@link PointTAccessProvider} by delegating to its own parent
 * {@code AccountBridgeHandler} - a {@code gateway} has no cloud access token of its own, the token is
 * account-scoped. This lets every child handler depend on {@code GatewayHandler} exactly the same
 * way {@code GatewayHandler} itself depends on {@code AccountBridgeHandler}.
 *
 * <p>
 * Since ADR-016 this handler additionally owns the <b>source decision</b>: the {@code apiSource}
 * parameter selects whether this gateway and its children read from the cloud or from the gateway's
 * own Local API. That decision lives in a {@link SourceAwareAccessProvider}, so the poll loop and
 * every child handler keep talking to one {@link PointTAccessProvider} without knowing that two
 * backends exist. Commands and the static gateway metadata always use the cloud, because the Local
 * API is read-only and knows nothing about the account.
 *
 * @author Bernd Weymann - Initial contribution
 */
@NonNullByDefault
public class GatewayHandler extends BaseBridgeHandler implements PointTAccessProvider {

    /** How often static gateway metadata (serial id, firmware/hardware version) is refreshed. */
    private static final long PROPERTIES_REFRESH_INTERVAL_DAYS = 1;

    /** Storage key of this gateway's Local API access token. */
    private static final String LOCAL_TOKEN_STORAGE_KEY = "localApiToken";

    /** How often the gateway is asked for a token while pairing is running. */
    private static final long PAIRING_RETRY_SECONDS = 3;

    /**
     * How long a pairing attempt waits for the button press on the gateway. The vendor documentation
     * grants five minutes after the WLAN and Wireless buttons have been pressed simultaneously.
     */
    private static final long PAIRING_WINDOW_SECONDS = 5 * 60;

    private final Logger logger = LoggerFactory.getLogger(GatewayHandler.class);
    private final HttpClient localApiHttpClient;
    private final Storage<String> localTokenStorage;

    private @Nullable GatewayConfiguration config;
    private @Nullable ResourcePollingSupport pollingSupport;
    private @Nullable ScheduledFuture<?> propertiesFuture;
    private @Nullable ScheduledFuture<?> pairingFuture;
    private @Nullable SourceAwareAccessProvider accessProvider;
    private @Nullable Runnable childDiscoveryScanTrigger;

    public GatewayHandler(Bridge bridge, HttpClient localApiHttpClient, Storage<String> localTokenStorage) {
        super(bridge);
        this.localApiHttpClient = localApiHttpClient;
        this.localTokenStorage = localTokenStorage;
    }

    /**
     * Wires up the callback that triggers a {@code ChildThingDiscoveryService} scan. Set once by
     * {@code BoschThermotechnologyHandlerFactory} right after construction, mirroring
     * {@code AccountBridgeHandler.setDiscoveryScanTrigger(...)} (ADR-004) one level down.
     */
    public void setChildDiscoveryScanTrigger(Runnable childDiscoveryScanTrigger) {
        this.childDiscoveryScanTrigger = childDiscoveryScanTrigger;
    }

    private void triggerChildDiscoveryScan() {
        Runnable trigger = childDiscoveryScanTrigger;
        if (trigger != null) {
            scheduler.execute(trigger);
        }
    }

    @Override
    public void initialize() {
        GatewayConfiguration currentConfig = getConfigAs(GatewayConfiguration.class);
        config = currentConfig;

        ApiSource requestedSource = parseApiSource(currentConfig.apiSource);
        boolean localRequested = requestedSource == ApiSource.LOCAL || requestedSource == ApiSource.AUTO;

        // A gateway id is needed for the cloud and for every write. In LOCAL mode reads do not need it,
        // because the Local API serves exactly one gateway - so it is only mandatory when the cloud is
        // actually used for reads.
        if (currentConfig.gatewayId.isBlank() && requestedSource != ApiSource.LOCAL) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "gatewayId must not be empty");
            return;
        }
        if (localRequested && currentConfig.gatewayAddress.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/gateway.status.local-api-not-configured");
            return;
        }

        SourceAwareAccessProvider provider = createAccessProvider(currentConfig, requestedSource, localRequested);
        accessProvider = provider;
        if (localRequested && provider.isLocalRequestedButUnpaired()) {
            // No token stored yet: tell the user to pair instead of silently reading from the cloud,
            // since the pairing runs through this Thing's own "pairing" channel.
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/gateway.status.local-api-not-paired");
            return;
        }

        updateStatus(ThingStatus.UNKNOWN);

        ResourcePollingSupport support = new ResourcePollingSupport(this::updateState,
                ThingStatusUpdater.of(this::updateStatus, this::updateStatus), this, currentConfig.gatewayId,
                systemChannelBindings());
        pollingSupport = support;
        support.start(scheduler, currentConfig.refreshInterval);

        propertiesFuture = scheduler.scheduleWithFixedDelay(this::fetchGatewayProperties, 0,
                PROPERTIES_REFRESH_INTERVAL_DAYS, TimeUnit.DAYS);

        updateLocalApiStatusChannel(provider);
    }

    private ApiSource parseApiSource(String configured) {
        if (API_SOURCE_LOCAL.equalsIgnoreCase(configured)) {
            return ApiSource.LOCAL;
        }
        if (API_SOURCE_AUTO.equalsIgnoreCase(configured)) {
            return ApiSource.AUTO;
        }
        return ApiSource.CLOUD;
    }

    /**
     * Builds the source decision for this gateway. The Local API client is only created when the user
     * asked for a local source <i>and</i> an address is configured - otherwise the gateway keeps
     * behaving exactly as before ADR-016.
     */
    private SourceAwareAccessProvider createAccessProvider(GatewayConfiguration currentConfig,
            ApiSource requestedSource, boolean localRequested) {
        LocalApiClient localApiClient = null;
        String localToken = null;
        if (localRequested) {
            localApiClient = new LocalApiClient(localApiHttpClient, new Gson(), currentConfig.gatewayAddress);
            localToken = localTokenStorage.get(LOCAL_TOKEN_STORAGE_KEY);
        }
        return new SourceAwareAccessProvider(cloudAccess(), localApiClient, localToken, requestedSource);
    }

    /**
     * @return the account-scoped cloud access this gateway delegates to; throws the same
     *         {@link PointTApiException} the previous direct delegation threw when the parent bridge
     *         is missing
     */
    private PointTAccessProvider cloudAccess() {
        return new PointTAccessProvider() {

            @Override
            public ResourceApi getApiClient() {
                return requireAccountBridge().getApiClient();
            }

            @Override
            public String getValidAccessToken() throws PointTApiException {
                return requireAccountBridge().getValidAccessToken();
            }

            @Override
            public void invalidateAccessToken() {
                AccountBridgeHandler bridgeHandler = getAccountBridgeHandler();
                if (bridgeHandler != null) {
                    bridgeHandler.invalidateAccessToken();
                }
            }

            private AccountBridgeHandler requireAccountBridge() {
                AccountBridgeHandler bridgeHandler = getAccountBridgeHandler();
                if (bridgeHandler == null) {
                    // getApiClient() cannot declare a checked exception (the interface does not), so
                    // this surfaces as the same IllegalStateException the previous direct delegation
                    // threw. Call sites that need a checked failure fetch a token first.
                    throw new IllegalStateException("Account bridge handler not available");
                }
                return bridgeHandler;
            }
        };
    }

    private void updateLocalApiStatusChannel(SourceAwareAccessProvider provider) {
        // getActiveSource() only ever reports CLOUD or LOCAL - AUTO is a request, never a resolved
        // state (see SourceAwareAccessProvider).
        String status;
        if (provider.getActiveSource() == ApiSource.LOCAL) {
            status = "LOCAL";
        } else {
            status = provider.isLocalRequestedButUnpaired() ? "LOCAL (not paired), reading from CLOUD" : "CLOUD";
        }
        updateState(CHANNEL_LOCAL_API_STATUS, new StringType(status));
    }

    @Override
    public void dispose() {
        ResourcePollingSupport support = pollingSupport;
        if (support != null) {
            support.stop();
        }
        pollingSupport = null;

        ScheduledFuture<?> propsFuture = propertiesFuture;
        if (propsFuture != null) {
            propsFuture.cancel(true);
        }
        propertiesFuture = null;

        ScheduledFuture<?> pairFuture = pairingFuture;
        if (pairFuture != null) {
            pairFuture.cancel(true);
        }
        pairingFuture = null;

        accessProvider = null;
    }

    @Override
    public void handleCommand(ChannelUID channelUID, Command command) {
        // The pairing channel is handled first and independently of the poll loop: while a gateway is
        // unpaired there is deliberately no polling support instance, and pairing is exactly what the
        // user needs to be able to start in that state (ADR-016).
        if (CHANNEL_LOCAL_API_PAIRING.equals(channelUID.getId())) {
            if (OnOffType.ON.equals(command)) {
                startPairing();
            } else {
                cancelPairing();
            }
            return;
        }
        ResourcePollingSupport support = pollingSupport;
        if (support == null) {
            updateStatus(ThingStatus.OFFLINE);
            return;
        }
        if (command instanceof RefreshType) {
            scheduler.execute(support::poll);
            return;
        }
        support.handleCommand(channelUID.getId(), command);
    }

    // --- Local API pairing (ADR-016) ---

    /**
     * Starts a pairing attempt against the gateway's Local API.
     *
     * <p>
     * The gateway only accepts a token request for a few minutes after the WLAN and Wireless buttons
     * have been pressed simultaneously, and answers HTTP 412 until then. The attempt therefore polls
     * on the openHAB scheduler with {@link #PAIRING_RETRY_SECONDS} delay until the token arrives or
     * {@link #PAIRING_WINDOW_SECONDS} have passed - deliberately not as a blocking wait, since
     * handler methods must return fast and bindings must not create their own threads.
     */
    public void startPairing() {
        GatewayConfiguration currentConfig = config;
        if (currentConfig == null) {
            return;
        }
        if (currentConfig.gatewayAddress.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/gateway.status.local-api-not-configured");
            return;
        }
        if (currentConfig.gatewayLogin.isBlank() || currentConfig.gatewayPassword.isBlank()) {
            updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/gateway.status.local-api-credentials-missing");
            return;
        }

        cancelPairing();
        updateState(CHANNEL_LOCAL_API_PAIRING, OnOffType.ON);
        updateStatus(ThingStatusDetail.CONFIGURATION_PENDING, "@text/gateway.status.local-api-pairing-button");

        LocalApiClient client = new LocalApiClient(localApiHttpClient, new Gson(), currentConfig.gatewayAddress);
        long deadline = System.currentTimeMillis() + PAIRING_WINDOW_SECONDS * 1000L;
        pairingFuture = scheduler.scheduleWithFixedDelay(() -> attemptPairing(client, deadline), 0,
                PAIRING_RETRY_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * One attempt of a running pairing window: ask for a token, store it and re-initialize the Thing
     * once it arrives, or give up when the window has passed.
     */
    private void attemptPairing(LocalApiClient client, long deadline) {
        GatewayConfiguration currentConfig = config;
        if (currentConfig == null) {
            cancelPairing();
            return;
        }

        try {
            String token = client.createAccessToken(currentConfig.gatewayLogin, currentConfig.gatewayPassword,
                    LOCAL_API_CLIENT_NAME);
            localTokenStorage.put(LOCAL_TOKEN_STORAGE_KEY, token);
            cancelPairing();
            logger.debug("Local API pairing for gateway {} succeeded, token stored", currentConfig.gatewayId);
            // Re-initialize so the source decision is taken again, now with a token available.
            scheduler.execute(this::initialize);
            return;
        } catch (PointTApiException e) {
            if (LocalApiClient.isPhysicalProximityMissing(e)) {
                // The expected answer while nobody has pressed the buttons yet - keep waiting.
                logger.debug("Gateway {} has not confirmed pairing yet, still waiting", currentConfig.gatewayId);
                if (System.currentTimeMillis() < deadline) {
                    return;
                }
            } else {
                logger.debug("Local API pairing attempt for gateway {} failed: {}", currentConfig.gatewayId,
                        e.getMessage());
            }
        }

        cancelPairing();
        updateStatus(ThingStatusDetail.CONFIGURATION_ERROR, "@text/gateway.status.local-api-pairing-retry");
    }

    /** Cancels a running pairing attempt and resets the channel that started it. */
    private void cancelPairing() {
        ScheduledFuture<?> pairFuture = pairingFuture;
        if (pairFuture != null) {
            pairFuture.cancel(true);
            pairingFuture = null;
            updateState(CHANNEL_LOCAL_API_PAIRING, OnOffType.OFF);
        }
    }

    /**
     * Once this gateway bridge transitions to {@code ONLINE}, also scan for its child things -
     * mirroring {@code AccountBridgeHandler}'s automatic scan-on-online behavior (ADR-004) one
     * level down, so heat pump/PV/pool/... things appear without a manual Inbox step. Only fires
     * on the actual transition (not every already-ONLINE poll cycle), by comparing against the
     * status before this call. The single-argument variants of {@code updateStatus} are covered too:
     * {@code updateStatus(ThingStatusDetail)} delegates to the detail variant below, and
     * {@code updateStatus(ThingStatus)} is overridden as well.
     */
    @Override
    protected void updateStatus(ThingStatus status) {
        boolean wasOnline = thing.getStatus() == ThingStatus.ONLINE;
        super.updateStatus(status);
        scanChildrenIfJustOnline(wasOnline);
    }

    @Override
    protected void updateStatus(ThingStatus status, @Nullable String description) {
        boolean wasOnline = thing.getStatus() == ThingStatus.ONLINE;
        super.updateStatus(status, description);
        scanChildrenIfJustOnline(wasOnline);
    }

    @Override
    protected void updateStatus(ThingStatusDetail statusDetail, @Nullable String description) {
        boolean wasOnline = thing.getStatus() == ThingStatus.ONLINE;
        super.updateStatus(statusDetail, description);
        scanChildrenIfJustOnline(wasOnline);
    }

    private void scanChildrenIfJustOnline(boolean wasOnline) {
        if (thing.getStatus() == ThingStatus.ONLINE && !wasOnline) {
            triggerChildDiscoveryScan();
        }
    }

    private List<ChannelResourceBinding> systemChannelBindings() {
        // wire values observed live (2026-10-08): allowedValues ["off","automatic","forcedHeat"];
        // case is tolerated on read
        OptionMapping seasonMode = OptionMapping.ofWireValues(CHANNEL_SYSTEM_SEASON_OPTIMIZER_MODE, "off", "automatic",
                "forcedHeat");
        return List.of(
                ChannelResourceBinding.readOnly(CHANNEL_SYSTEM_OUTDOOR_TEMPERATURE, OUTDOOR_TEMPERATURE,
                        StateMappers::temperature),
                ChannelResourceBinding.readWrite(CHANNEL_SYSTEM_AWAY_MODE_ENABLED, AWAY_MODE_ENABLED,
                        StateMappers::onOff, CommandWriters.onOffTokens("on", "off")),
                // ADR-014: silent mode declares allowedValues ["off","auto","on"] (observed live
                // 2026-10-09). A Switch cannot express three states, so "auto" is reported as ON
                // (activeUnlessOff) instead of looking like an inactive mode. The decompiled app
                // writes it with a PutStringModel {@code {"value":"on"|"off"|"auto"}} - a JSON
                // boolean is not the vendor's payload shape (see ADR-014).
                ChannelResourceBinding.readWrite(CHANNEL_SYSTEM_SILENT_MODE_ENABLED, SILENT_MODE_ENABLED,
                        StateMappers::activeUnlessOff, CommandWriters.onOffTokens("on", "off")),
                ChannelResourceBinding.readWrite(CHANNEL_SYSTEM_SEASON_OPTIMIZER_MODE, SEASON_OPTIMIZER_MODE,
                        seasonMode::toState, seasonMode::toJson),
                ChannelResourceBinding.readOnly(CHANNEL_SYSTEM_HOLIDAY_MODE_ACTIVE, HOLIDAY_MODE_ACTIVE,
                        StateMappers::hasEntries),
                ChannelResourceBinding.readOnly(CHANNEL_NOTIFICATIONS_ACTIVE, NOTIFICATIONS, StateMappers::entryCount));
    }

    /**
     * Fetches static gateway metadata (serial id, firmware/hardware version) and stores it as Thing
     * properties. Runs on its own {@link #PROPERTIES_REFRESH_INTERVAL_DAYS}-based schedule, entirely
     * independent of the regular data poll - unlike that poll, a failure here is logged only and
     * never changes {@link ThingStatus}, since this is auxiliary metadata.
     */
    private void fetchGatewayProperties() {
        GatewayConfiguration currentConfig = config;
        if (currentConfig == null) {
            logger.debug("Skipping gateway properties refresh - configuration not ready yet");
            return;
        }

        try {
            // Static metadata is cloud-only: the Local API knows no serial id, and this schedule is
            // independent of the read source anyway (ADR-016).
            SourceAwareAccessProvider provider = accessProvider;
            if (provider == null) {
                return;
            }
            String accessToken = provider.getCloudAccessToken();
            ResourceApi apiClient = provider.getWriteApiClient();
            String gatewayId = currentConfig.gatewayId;
            if (gatewayId.isBlank()) {
                return;
            }

            Map<String, String> properties = new HashMap<>();
            putResourceValueAsString(properties, PROPERTY_SERIAL_ID,
                    apiClient.getResource(accessToken, gatewayId, GATEWAY_SERIAL_ID).value);
            putResourceValueAsString(properties, PROPERTY_FIRMWARE_VERSION,
                    apiClient.getResource(accessToken, gatewayId, GATEWAY_FIRMWARE_VERSION).value);
            putResourceValueAsString(properties, PROPERTY_HARDWARE_VERSION,
                    apiClient.getResource(accessToken, gatewayId, GATEWAY_HARDWARE_VERSION).value);
            if (!properties.isEmpty()) {
                updateProperties(properties);
            }
        } catch (PointTAuthException e) {
            invalidateCloudAccessToken();
            logger.debug("Access token rejected while refreshing gateway properties: {}", e.getMessage());
        } catch (PointTApiException e) {
            // Will simply retry on the next scheduled run - this is metadata, not a channel update,
            // so it must not affect ThingStatus, which the regular data poll owns exclusively.
            // A LOCAL-only gateway without an authorized account lands here, which is expected.
            logger.debug("Could not refresh gateway properties, will retry on next scheduled run: {}", e.getMessage());
        }
    }

    private void putResourceValueAsString(Map<String, String> properties, String propertyKey,
            @Nullable JsonElement value) {
        if (value != null && value.isJsonPrimitive()) {
            properties.put(propertyKey, value.getAsString());
        }
    }

    private void invalidateCloudAccessToken() {
        AccountBridgeHandler bridgeHandler = getAccountBridgeHandler();
        if (bridgeHandler != null) {
            bridgeHandler.invalidateAccessToken();
        }
    }

    // --- PointTAccessProvider, delegating to the resolved source - see class Javadoc ---

    @Override
    public ResourceApi getApiClient() {
        return requireAccessProvider().getApiClient();
    }

    @Override
    public String getValidAccessToken() throws PointTAuthException, PointTApiException {
        return requireAccessProvider().getValidAccessToken();
    }

    @Override
    public void invalidateAccessToken() {
        SourceAwareAccessProvider provider = accessProvider;
        if (provider != null) {
            provider.invalidateAccessToken();
        }
    }

    private PointTAccessProvider requireAccessProvider() {
        SourceAwareAccessProvider provider = accessProvider;
        if (provider == null) {
            // Mirrors the previous behaviour of the direct account-bridge delegation: call sites
            // fetch a token first, which throws the checked exception in this same situation.
            throw new IllegalStateException("Access provider not available");
        }
        return provider;
    }

    private @Nullable AccountBridgeHandler getAccountBridgeHandler() {
        Bridge bridge = getBridge();
        if (bridge == null) {
            return null;
        }
        return bridge.getHandler() instanceof AccountBridgeHandler handler ? handler : null;
    }
}
