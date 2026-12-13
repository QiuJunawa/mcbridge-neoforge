package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.chat.ChatHistory;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** Consumes the flush key on the client tick and publishes the pending chat batch. */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ChatBatchKeyHandler {

    private ChatBatchKeyHandler() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (ChatBatchKeyBinding.FLUSH_PENDING != null && ChatBatchKeyBinding.FLUSH_PENDING.consumeClick()) {
            ChatHistory.get().flushPending("shortcut");
        }
    }
}
