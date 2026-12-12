package com.qiujunawa.mcbridge.client.webview;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.config.BridgeConfig.WebViewLayout;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

import java.util.UUID;

/** Owns the in-game embedded browser lifecycle. */
public final class WebViewManager {

    private static final WebViewManager INSTANCE = new WebViewManager();
    private static final Logger LOGGER = LogUtils.getLogger();

    private final String session = UUID.randomUUID().toString();
    private WebViewScreen activeScreen;
    private WebViewLayout layoutOverride;

    private WebViewManager() {
    }

    public static WebViewManager get() {
        return INSTANCE;
    }

    public String session() {
        return session;
    }

    public synchronized boolean isOpen() {
        return activeScreen != null;
    }

    public synchronized void toggle() {
        if (isOpen()) {
            close();
        } else {
            open();
        }
    }

    public synchronized void open() {
        Minecraft mc = Minecraft.getInstance();
        if (!BridgeConfig.CONFIG.webviewEnabled.get()) {
            feedback(mc, "WebView is disabled in mcbridge-common.toml.");
            return;
        }
        if (activeScreen != null) {
            if (activeScreen.isBrowserReady()) {
                LOGGER.debug("WebView already open with a ready browser.");
                return;
            }
            LOGGER.info("Replacing failed WebView screen and retrying browser creation.");
            close();
        }
        WebViewLayout layout = layoutOverride != null ? layoutOverride : BridgeConfig.CONFIG.webviewLayout.get();
        activeScreen = new WebViewScreen(this, session, layout);
        activeScreen.attach(mc);
        mc.setScreen(activeScreen);
        LOGGER.info("WebView screen opened: layout={}", layout);
    }

    public synchronized void close() {
        LOGGER.info("Closing WebView screen.");
        Minecraft mc = Minecraft.getInstance();
        WebViewScreen screen = activeScreen;
        activeScreen = null;
        if (screen != null) {
            screen.closeBrowser();
        }
        if (mc != null && mc.screen == screen) {
            mc.setScreen(null);
        }
    }

    public synchronized void refresh() {
        if (activeScreen != null) {
            activeScreen.reloadBrowser();
        }
    }

    public synchronized void setLayout(WebViewLayout layout) {
        this.layoutOverride = layout;
        if (activeScreen != null) {
            activeScreen.applyLayout(layout);
        }
    }

    synchronized void onScreenClosed(WebViewScreen screen) {
        if (activeScreen == screen) {
            activeScreen = null;
        }
    }

    private static void feedback(Minecraft mc, String message) {
        if (mc != null && mc.player != null) {
            mc.player.sendSystemMessage(Component.literal(message));
        }
    }
}
