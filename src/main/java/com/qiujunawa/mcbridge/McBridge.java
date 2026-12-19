package com.qiujunawa.mcbridge;

import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.BridgeServer;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import org.slf4j.Logger;

/**
 * Mod entry point for MC Bridge remaster.
 *
 * <p>The mod exposes a local JSON HTTP service for external AOH plugins. It does not
 * bundle a web page, embedded browser, HUD screen or MCEF dependency. Chat history and
 * reply behavior are configured from the AOH Bridge plugin panel.</p>
 */
@Mod(McBridge.MODID)
public final class McBridge {

    public static final String MODID = "mcbridge";
    public static final String MOD_VERSION = "2.4.1";
    private static final Logger LOGGER = LogUtils.getLogger();

    public McBridge(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, BridgeConfig.SPEC);
        modEventBus.addListener(this::commonSetup);
        modEventBus.addListener(this::onConfigReloaded);
    }

    private void onConfigReloaded(ModConfigEvent.Reloading event) {
        AgentRuntime.get().onToolsConfigChanged();
    }

    private void commonSetup(FMLCommonSetupEvent event) {
        if (!BridgeConfig.CONFIG.enabled.get()) {
            LOGGER.info("MC Bridge is disabled in configuration.");
            return;
        }
        BridgeServer.start();
        LOGGER.info(
                "MC Bridge listening on {}:{} (mode={})",
                BridgeConfig.CONFIG.bindMode.get().host(),
                BridgeConfig.CONFIG.port.get(),
                BridgeConfig.CONFIG.bindMode.get().name()
        );
    }
}
