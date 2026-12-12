package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.client.webview.WebViewManager;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.config.BridgeConfig.OverlayAnchor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;

import java.util.List;
import java.util.Map;

/** Right-side draggable HUD overlay for the in-game agent. */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AgentOverlay {

    private static final int HEADER_HEIGHT = 20;
    private static final int BUTTON_WIDTH = 18;
    private static final int DEFAULT_WIDTH = 320;

    private static int boundsX;
    private static int boundsY;
    private static int boundsWidth = DEFAULT_WIDTH;
    private static int boundsHeight = 220;
    private static int screenWidth;
    private static int screenHeight;
    private static boolean dragging;
    private static int dragOffsetX;
    private static int dragOffsetY;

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

        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            return;
        }
        if (mc.screen != null) {
            dragging = false;
            return;
        }
        if (dragging) {
            int mouseX = scaledMouseX(mc, mc.mouseHandler.xpos());
            int mouseY = scaledMouseY(mc, mc.mouseHandler.ypos());
            boundsX = clamp(mouseX - dragOffsetX, 0, Math.max(0, screenWidth - boundsWidth));
            boundsY = clamp(mouseY - dragOffsetY, 0, Math.max(0, screenHeight - boundsHeight));
            saveBounds();
        }
    }

    @SubscribeEvent
    public static void onMousePre(InputEvent.MouseButton.Pre event) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.agentEnabled.get() || !config.overlayVisible.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.screen != null) {
            return;
        }
        if (event.getButton() != 0) {
            return;
        }

        layout(mc);
        int mouseX = scaledMouseX(mc, mc.mouseHandler.xpos());
        int mouseY = scaledMouseY(mc, mc.mouseHandler.ypos());

        if (event.getAction() == 1) {
            int buttonX = boundsX + boundsWidth - BUTTON_WIDTH - 4;
            boolean onButton = mouseX >= buttonX && mouseX < buttonX + BUTTON_WIDTH
                    && mouseY >= boundsY + 2 && mouseY < boundsY + HEADER_HEIGHT - 2;
            if (onButton) {
                config.overlayCollapsed.set(!config.overlayCollapsed.get());
                dragging = false;
                event.setCanceled(true);
                return;
            }

            boolean onHeader = mouseX >= boundsX && mouseX < boundsX + boundsWidth
                    && mouseY >= boundsY && mouseY < boundsY + HEADER_HEIGHT;
            if (onHeader) {
                dragging = true;
                dragOffsetX = mouseX - boundsX;
                dragOffsetY = mouseY - boundsY;
                event.setCanceled(true);
            }
        } else if (event.getAction() == 0) {
            dragging = false;
        }
    }

    @SubscribeEvent
    public static void onRenderGui(RenderGuiEvent.Post event) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.agentEnabled.get() || !config.overlayVisible.get()) {
            return;
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.font == null) {
            return;
        }
        layout(mc);
        render(event.getGuiGraphics(), mc.font, AgentRuntime.get());
    }

    private static void layout(Minecraft mc) {
        screenWidth = mc.getWindow().getGuiScaledWidth();
        screenHeight = mc.getWindow().getGuiScaledHeight();
        BridgeConfig config = BridgeConfig.CONFIG;
        boundsWidth = DEFAULT_WIDTH;
        boundsHeight = config.overlayCollapsed.get() ? HEADER_HEIGHT : Math.max(160, screenHeight - 16);

        int offsetX = config.overlayOffsetX.get();
        int offsetY = config.overlayOffsetY.get();
        OverlayAnchor anchor = config.overlayAnchor.get();

        switch (anchor) {
            case TOP_LEFT -> {
                boundsX = offsetX;
                boundsY = offsetY;
            }
            case TOP_RIGHT -> {
                boundsX = screenWidth - boundsWidth - offsetX;
                boundsY = offsetY;
            }
            case BOTTOM_LEFT -> {
                boundsX = offsetX;
                boundsY = screenHeight - boundsHeight - offsetY;
            }
            case BOTTOM_RIGHT -> {
                boundsX = screenWidth - boundsWidth - offsetX;
                boundsY = screenHeight - boundsHeight - offsetY;
            }
        }

        boundsX = clamp(boundsX, 0, Math.max(0, screenWidth - boundsWidth));
        boundsY = clamp(boundsY, 0, Math.max(0, screenHeight - boundsHeight));
    }

    private static void saveBounds() {
        BridgeConfig config = BridgeConfig.CONFIG;
        OverlayAnchor anchor = config.overlayAnchor.get();
        int offsetX = 0;
        int offsetY = 0;
        switch (anchor) {
            case TOP_LEFT -> {
                offsetX = boundsX;
                offsetY = boundsY;
            }
            case TOP_RIGHT -> {
                offsetX = screenWidth - boundsX - boundsWidth;
                offsetY = boundsY;
            }
            case BOTTOM_LEFT -> {
                offsetX = boundsX;
                offsetY = screenHeight - boundsY - boundsHeight;
            }
            case BOTTOM_RIGHT -> {
                offsetX = screenWidth - boundsX - boundsWidth;
                offsetY = screenHeight - boundsY - boundsHeight;
            }
        }
        config.overlayOffsetX.set(clamp(offsetX, 0, 4096));
        config.overlayOffsetY.set(clamp(offsetY, 0, 4096));
    }

    private static void render(GuiGraphics graphics, Font font, AgentRuntime runtime) {
        boolean collapsed = BridgeConfig.CONFIG.overlayCollapsed.get();
        graphics.fill(boundsX, boundsY, boundsX + boundsWidth, boundsY + boundsHeight, 0xC811151A);
        graphics.fill(boundsX, boundsY, boundsX + boundsWidth, boundsY + 1, 0xFF3A4A5A);
        graphics.fill(boundsX, boundsY + boundsHeight - 1, boundsX + boundsWidth, boundsY + boundsHeight, 0xFF3A4A5A);
        graphics.fill(boundsX, boundsY, boundsX + 1, boundsY + boundsHeight, 0xFF3A4A5A);
        graphics.fill(boundsX + boundsWidth - 1, boundsY, boundsX + boundsWidth, boundsY + boundsHeight, 0xFF3A4A5A);

        Map<String, Object> status = runtime.status();
        String header = "mcbridge Agent · " + status.get("state") + " · " + status.get("model");
        graphics.drawString(font, Component.literal(header), boundsX + 8, boundsY + 6, 0xFFE8F0E8, false);

        int buttonX = boundsX + boundsWidth - BUTTON_WIDTH - 4;
        String buttonLabel = collapsed ? "[+]" : "[-]";
        graphics.drawString(font, Component.literal(buttonLabel), buttonX, boundsY + 5, 0xFF9FB4C4, false);

        if (collapsed) {
            return;
        }

        int contentTop = boundsY + HEADER_HEIGHT + 4;
        int contentBottom = boundsY + boundsHeight - 22;
        int y = contentBottom;

        List<Map<String, Object>> views = runtime.views();
        for (int i = views.size() - 1; i >= 0; i--) {
            Map<String, Object> view = views.get(i);
            List<FormattedCharSequence> lines = font.split(Component.literal(displayText(view)), boundsWidth - 18);
            for (int j = lines.size() - 1; j >= 0; j--) {
                y -= font.lineHeight + 2;
                if (y < contentTop) {
                    break;
                }
                graphics.drawString(font, lines.get(j), boundsX + 9, y, colorFor(view), false);
            }
            if (y < contentTop) {
                break;
            }
        }

        String footer = "/ai <消息> · /ai stop · /ai toggle · FS=" + status.get("fsMode") + "  CMD=" + status.get("cmdMode");
        graphics.drawString(font, Component.literal(footer), boundsX + 8, boundsY + boundsHeight - 14, 0xFF9FB4C4, false);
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

    private static int scaledMouseX(Minecraft mc, double rawX) {
        var window = mc.getWindow();
        return (int) Math.round(rawX * window.getGuiScaledWidth() / Math.max(1, window.getScreenWidth()));
    }

    private static int scaledMouseY(Minecraft mc, double rawY) {
        var window = mc.getWindow();
        return (int) Math.round(rawY * window.getGuiScaledHeight() / Math.max(1, window.getScreenHeight()));
    }

    private static int clamp(int value, int min, int max) {
        if (max < min) {
            return min;
        }
        return Math.max(min, Math.min(max, value));
    }
}
