package com.qiujunawa.mcbridge.client;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.settings.KeyConflictContext;
import org.lwjgl.glfw.GLFW;

/**
 * Client key mapping for flushing buffered chat messages to the bridge history.
 *
 * <p>The key can be rebound in the vanilla controls screen. The binding itself does not
 * open a GUI or embedded browser.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ChatBatchKeyBinding {

    public static KeyMapping FLUSH_PENDING;

    private ChatBatchKeyBinding() {
    }

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        FLUSH_PENDING = new KeyMapping(
                "key.mcbridge.flush_chat_batch",
                KeyConflictContext.IN_GAME,
                InputConstants.Type.KEYSYM,
                GLFW.GLFW_KEY_J,
                KeyMapping.CATEGORY_MISC
        );
        event.register(FLUSH_PENDING);
    }
}
