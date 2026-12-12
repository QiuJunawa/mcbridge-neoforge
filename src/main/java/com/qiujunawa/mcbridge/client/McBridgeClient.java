package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.McBridge;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.gui.ConfigurationScreen;
import net.neoforged.neoforge.client.gui.IConfigScreenFactory;

/** Client-only entry point for mcbridge screen factories. */
@Mod(value = McBridge.MODID, dist = Dist.CLIENT)
public final class McBridgeClient {

    public McBridgeClient(ModContainer modContainer) {
        modContainer.registerExtensionPoint(IConfigScreenFactory.class, ConfigurationScreen::new);
    }
}
