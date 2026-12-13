package com.qiujunawa.mcbridge.chat;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.ServerChatEvent;

/**
 * Dedicated-server chat listener for the bridge history.
 *
 * <p>Player messages are captured on the server thread and copied into the bounded
 * in-memory history. The mod does not decide whether to answer; that is done by the
 * external AOH plugin after reading this history.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.DEDICATED_SERVER, bus = EventBusSubscriber.Bus.GAME)
public final class ChatCaptureServer {

    private ChatCaptureServer() {
    }

    @SubscribeEvent
    public static void onServerChat(ServerChatEvent event) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.chatEnabled.get() || !config.watchOtherPlayers.get()) {
            return;
        }

        ServerPlayer player = event.getPlayer();
        String senderName = player.getGameProfile().getName();
        String message = event.getRawText() == null || event.getRawText().isBlank()
                ? event.getMessage().getString()
                : event.getRawText();

        ChatHistory.get().record(
                "server",
                senderName,
                player.getUUID().toString(),
                message,
                false,
                "",
                "ServerChatEvent"
        );
    }
}
