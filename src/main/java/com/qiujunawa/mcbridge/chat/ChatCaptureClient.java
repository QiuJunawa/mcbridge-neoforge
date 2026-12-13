package com.qiujunawa.mcbridge.chat;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;

/**
 * Client-side chat listener for the bridge history.
 *
 * <p>This only reads visible chat messages; it does not open a browser, modify the chat
 * screen or intercept input. External AOH plugins read the bounded history over HTTP.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ChatCaptureClient {

    private ChatCaptureClient() {
    }

    @SubscribeEvent
    public static void onClientChatReceived(ClientChatReceivedEvent event) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.chatEnabled.get()) {
            return;
        }

        boolean system = event.isSystem();
        if (system) {
            var recorded = ChatHistory.get().record(
                    "client",
                    "System",
                    event.getSender().toString(),
                    event.getMessage().getString(),
                    true,
                    "",
                    "ClientChatReceivedEvent.System"
            );
            if (recorded != null) {
                ClientUiCapture.markNetworkRecorded();
            }
            return;
        }

        if (!config.watchOtherPlayers.get()) {
            return;
        }

        Minecraft mc = Minecraft.getInstance();
        LocalPlayer localPlayer = mc == null ? null : mc.player;
        if (config.ignoreSelf.get() && localPlayer != null && event.getSender().equals(localPlayer.getUUID())) {
            return;
        }

        String senderName = "";
        String targetName = "";
        if (event.getBoundChatType() != null) {
            Component name = event.getBoundChatType().name();
            senderName = name == null ? "" : name.getString();
            targetName = event.getBoundChatType().targetName()
                    .map(Component::getString)
                    .orElse("");
        }

        var recorded = ChatHistory.get().record(
                "client",
                senderName,
                event.getSender().toString(),
                event.getMessage().getString(),
                false,
                targetName,
                "ClientChatReceivedEvent.Player"
        );
        if (recorded != null) {
            ClientUiCapture.markNetworkRecorded();
        }
    }
}
