package com.qiujunawa.mcbridge;

import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.client.McBridgeConfigScreen;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.BridgeServer;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.config.ModConfigEvent;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;
import org.slf4j.Logger;

/**
 * Mod entry point for MC Bridge.
 *
 * <p>The mod embeds a local JSON HTTP service and an offline copy of the AOH v2 UI.
 * External plugins, AI clients or local tools call the authenticated endpoints below.</p>
 */
@Mod(McBridge.MODID)
public final class McBridge {

    public static final String MODID = "mcbridge";
    public static final String MOD_VERSION = "1.5.1";
    private static final Logger LOGGER = LogUtils.getLogger();

    public McBridge(IEventBus modEventBus, ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, BridgeConfig.SPEC);
        if (FMLEnvironment.dist == Dist.CLIENT) {
            modContainer.registerExtensionPoint(IConfigScreenFactory.class,
                    (container, previous) -> new McBridgeConfigScreen(previous));
        }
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
