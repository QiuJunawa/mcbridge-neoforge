package com.qiujunawa.mcbridge.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/** Key bindings for the in-game agent overlay. */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AgentKeyBindings {

    public static KeyMapping TOGGLE;
    public static KeyMapping WEBVIEW_TOGGLE;

    private AgentKeyBindings() {
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        TOGGLE = new KeyMapping(
                "key.mcbridge.ai_toggle",
                KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_G,
                KeyMapping.CATEGORY_MISC
        );
        WEBVIEW_TOGGLE = new KeyMapping(
                "key.mcbridge.webview_toggle",
                KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_B,
                KeyMapping.CATEGORY_MISC
        );
        event.register(TOGGLE);
        event.register(WEBVIEW_TOGGLE);
    }
}
