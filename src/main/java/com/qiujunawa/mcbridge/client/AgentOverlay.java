package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.client.webview.WebViewManager;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.List;
import java.util.Map;

/** Right-half persistent HUD overlay for the in-game agent. */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AgentOverlay {

    private AgentOverlay() {
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (AgentKeyBindings.TOGGLE != null && AgentKeyBindings.TOGGLE.consumeClick()) {
            BridgeConfig.CONFIG.overlayVisible.set(!BridgeConfig.CONFIG.overlayVisible.get());
        }
        if (AgentKeyBindings.WEBVIEW_TOGGLE != null && AgentKeyBindings.WEBVIEW_TOGGLE.consumeClick()) {
            WebViewManager.get().toggle();
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        if (!BridgeConfig.CONFIG.agentEnabled.get() || !BridgeConfig.CONFIG.overlayVisible.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return;
        }
        render(event.getGuiGraphics(), mc.font, AgentRuntime.get());
    }

    private static void render(GuiGraphics graphics, Font font, AgentRuntime runtime) {
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        int panelRight = width - 8;
        int panelLeft = Math.max(width / 2 + 8, panelRight - 320);
        int panelTop = 8;
        int panelBottom = height - 8;
        int panelWidth = panelRight - panelLeft;

        graphics.fill(panelLeft, panelTop, panelRight, panelBottom, 0xC811151A);
        graphics.fill(panelLeft, panelTop, panelRight, panelTop + 1, 0xFF3A4A5A);
        graphics.fill(panelLeft, panelBottom - 1, panelRight, panelBottom, 0xFF3A4A5A);
        graphics.fill(panelLeft, panelTop, panelLeft + 1, panelBottom, 0xFF3A4A5A);
        graphics.fill(panelRight - 1, panelTop, panelRight, panelBottom, 0xFF3A4A5A);

        Map<String, Object> status = runtime.status();
        String header = "mcbridge Agent · " + status.get("state") + " · " + status.get("model");
        graphics.drawString(font, Component.literal(header), panelLeft + 8, panelTop + 6, 0xFFE8F0E8, false);

        int contentTop = panelTop + 24;
        int contentBottom = panelBottom - 22;
        int y = contentBottom;

        List<Map<String, Object>> views = runtime.views();
        for (int i = views.size() - 1; i >= 0; i--) {
            Map<String, Object> view = views.get(i);
            List<FormattedCharSequence> lines = font.split(Component.literal(displayText(view)), panelWidth - 18);
            for (int j = lines.size() - 1; j >= 0; j--) {
                y -= font.lineHeight + 2;
                if (y < contentTop) {
                    break;
                }
                graphics.drawString(font, lines.get(j), panelLeft + 9, y, colorFor(view), false);
            }
            if (y < contentTop) {
                break;
            }
        }

        String footer = "/ai <消息>  ·  /ai stop  ·  /ai toggle  ·  FS=" + status.get("fsMode") + "  CMD=" + status.get("cmdMode");
        graphics.drawString(font, Component.literal(footer), panelLeft + 8, panelBottom - 14, 0xFF9FB4C4, false);
    }

    private static String displayText(Map<String, Object> view) {
        String role = String.valueOf(view.getOrDefault("role", "assistant"));
        String content = String.valueOf(view.getOrDefault("content", ""));
        String toolName = String.valueOf(view.getOrDefault("toolName", ""));
        String status = String.valueOf(view.getOrDefault("status", ""));
        if ("tool".equals(role)) {
            String header = "[tool] " + toolName + (status.isBlank() ? "" : " · " + status);
            return content.isBlank() ? header : header + "\n" + content;
        }
        if ("user".equals(role)) {
            return "> " + content;
        }
        return content;
    }

    private static int colorFor(Map<String, Object> view) {
        String role = String.valueOf(view.getOrDefault("role", "assistant"));
        String status = String.valueOf(view.getOrDefault("status", ""));
        if ("error".equals(status)) {
            return 0xFFF0A0A0;
        }
        return switch (role) {
            case "user" -> 0xFFB3D9FF;
            case "tool" -> 0xFFB8E6C9;
            default -> 0xFFE8F0E8;
        };
    }
}
