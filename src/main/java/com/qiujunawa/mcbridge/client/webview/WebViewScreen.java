package com.qiujunawa.mcbridge.client.webview;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFBrowser;
import com.cinemamod.mcef.MCEFClient;
import org.cef.CefSettings;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefDisplayHandlerAdapter;
import org.cef.handler.CefLoadHandler;
import org.cef.handler.CefLoadHandlerAdapter;
import com.qiujunawa.mcbridge.client.AgentKeyBindings;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.config.BridgeConfig.WebViewLayout;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;
import com.mojang.logging.LogUtils;
import org.slf4j.Logger;

/** Screen that hosts one MCEF browser and forwards game input to it. */
public final class WebViewScreen extends Screen {

    private static final Logger LOGGER = LogUtils.getLogger();

    private final WebViewManager manager;
    private final String session;
    private WebViewLayout layout;
    private MCEFBrowser browser;
    private volatile LoadState loadState = LoadState.INIT;
    private volatile String loadMessage = "";

    private enum LoadState {
        INIT, LOADING, LOADED, ERROR
    }

    private int boundsX;
    private int boundsY;
    private int boundsWidth;
    private int boundsHeight;
    private int closeHandleX;
    private int closeHandleY;
    private static final int CLOSE_HANDLE_SIZE = 18;

    public WebViewScreen(WebViewManager manager, String session, WebViewLayout layout) {
        super(Component.literal("MC Bridge WebView"));
        this.manager = manager;
        this.session = session;
        this.layout = layout;
    }

    /** Binds the Minecraft instance before {@link Minecraft#setScreen} in case a screen event intercepts it. */
    public void attach(Minecraft mc) {
        if (mc == null || this.minecraft != null) {
            return;
        }
        init(mc, mc.getWindow().getGuiScaledWidth(), mc.getWindow().getGuiScaledHeight());
    }

    @Override
    protected void init() {
        super.init();
        if (browser == null) {
            if (!MCEF.isInitialized() && !MCEF.initialize()) {
                LOGGER.error("MCEF initialization failed; WebView browser was not created.");
                resizeBrowser();
                return;
            }
            try {
                String url = WebUrlBuilder.build(BridgeConfig.CONFIG, session, layout);
                browser = MCEF.createBrowser(url, BridgeConfig.CONFIG.webviewTransparent.get());
                attachLoadHandlers(browser);
                LOGGER.info("MCEF browser created successfully.");
            } catch (RuntimeException e) {
                LOGGER.error("MCEF browser creation threw an exception.", e);
                browser = null;
                loadState = LoadState.ERROR;
                loadMessage = "浏览器创建异常：" + e.getClass().getSimpleName();
            }
        }
        resizeBrowser();
    }

    @Override
    public void resize(Minecraft minecraft, int width, int height) {
        super.resize(minecraft, width, height);
        resizeBrowser();
    }

    public void applyLayout(WebViewLayout nextLayout) {
        this.layout = nextLayout;
        resizeBrowser();
    }

    public void reloadBrowser() {
        if (browser != null) {
            browser.reload();
        }
    }

    public boolean isBrowserReady() {
        return browser != null;
    }

    public void closeBrowser() {
        if (browser != null) {
            LOGGER.info("Closing MCEF browser.");
            browser.close();
            browser = null;
        }
        loadState = LoadState.INIT;
        loadMessage = "";
        manager.onScreenClosed(this);
    }

    private void attachLoadHandlers(MCEFBrowser target) {
        MCEFClient client = MCEF.getClient();
        if (client == null || target == null) {
            return;
        }
        client.addLoadHandler(new CefLoadHandlerAdapter() {
            @Override
            public void onLoadingStateChange(CefBrowser b, boolean loading, boolean canGoBack, boolean canGoForward) {
                if (b != target) return;
                loadState = loading ? LoadState.LOADING : LoadState.LOADED;
            }

            @Override
            public void onLoadEnd(CefBrowser b, CefFrame frame, int httpStatusCode) {
                if (b == target) loadState = LoadState.LOADED;
            }

            @Override
            public void onLoadError(CefBrowser b, CefFrame frame, CefLoadHandler.ErrorCode code, String message, String url) {
                if (b != target) return;
                loadState = LoadState.ERROR;
                loadMessage = message == null || message.isBlank() ? "页面加载失败" : message;
                LOGGER.error("MCEF page load failed: code={}, message={}", code, message);
            }
        });
        client.addDisplayHandler(new CefDisplayHandlerAdapter() {
            @Override
            public boolean onConsoleMessage(CefBrowser b, CefSettings.LogSeverity severity, String message, String source, int line) {
                if (b == target && (severity == CefSettings.LogSeverity.LOGSEVERITY_ERROR
                        || severity == CefSettings.LogSeverity.LOGSEVERITY_WARNING)) {
                    LOGGER.warn("MCEF console [{}:{}] {}", source, line, message);
                }
                return false;
            }
        });
    }

    @Override
    public void onClose() {
        closeBrowser();
        super.onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        Minecraft mc = runtime();
        if (mc == null) {
            return;
        }
        if (this.minecraft != null) {
            super.render(graphics, mouseX, mouseY, partialTick);
        } else {
            // Defensive path: a Screen should always pass through init(Minecraft, ...) before render.
            // Keep drawing a local fallback instead of letting Screen.renderBackground dereference a null minecraft.
            graphics.fill(0, 0, viewWidth(), viewHeight(), 0xFF11151A);
        }
        graphics.fill(boundsX, boundsY, boundsX + boundsWidth, boundsY + boundsHeight, 0xFF11151A);
        if (browser == null) {
            graphics.drawString(font(), "MCEF is unavailable; press the WebView key again to retry.",
                    boundsX + 8, boundsY + 8, 0xFFD9DEE8, false);
            return;
        }

        RenderSystem.disableDepthTest();
        RenderSystem.setShader(GameRenderer::getPositionTexColorShader);
        RenderSystem.setShaderTexture(0, browser.getRenderer().getTextureID());

        Tesselator tesselator = Tesselator.getInstance();
        BufferBuilder builder = tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR);
        builder.addVertex(boundsX, boundsY, 0F).setUv(0F, 1F).setColor(255, 255, 255, 255);
        builder.addVertex(boundsX + boundsWidth, boundsY, 0F).setUv(1F, 1F).setColor(255, 255, 255, 255);
        builder.addVertex(boundsX + boundsWidth, boundsY + boundsHeight, 0F).setUv(1F, 0F).setColor(255, 255, 255, 255);
        builder.addVertex(boundsX, boundsY + boundsHeight, 0F).setUv(0F, 0F).setColor(255, 255, 255, 255);
        BufferUploader.drawWithShader(builder.build());

        RenderSystem.setShaderTexture(0, 0);
        RenderSystem.enableDepthTest();

        drawStatus(graphics);

        graphics.fill(closeHandleX, closeHandleY, closeHandleX + CLOSE_HANDLE_SIZE,
                closeHandleY + CLOSE_HANDLE_SIZE, 0xCC222831);
        graphics.drawString(font(), "×", closeHandleX + 5, closeHandleY + 5, 0xFFFFFFFF, true);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (inside(mouseX, mouseY) && onCloseHandle(mouseX, mouseY)) {
            manager.close();
            return true;
        }
        if (inside(mouseX, mouseY) && browser != null) {
            browser.sendMousePress(localX(mouseX), localY(mouseY), button);
            browser.setFocus(true);
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (inside(mouseX, mouseY) && browser != null) {
            browser.sendMouseRelease(localX(mouseX), localY(mouseY), button);
            browser.setFocus(true);
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public void mouseMoved(double mouseX, double mouseY) {
        if (inside(mouseX, mouseY) && browser != null) {
            browser.sendMouseMove(localX(mouseX), localY(mouseY));
        }
        super.mouseMoved(mouseX, mouseY);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (inside(mouseX, mouseY) && browser != null) {
            browser.sendMouseMove(localX(mouseX), localY(mouseY));
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (inside(mouseX, mouseY) && browser != null) {
            browser.sendMouseWheel(localX(mouseX), localY(mouseY), scrollY, 0);
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (AgentKeyBindings.WEBVIEW_TOGGLE != null && AgentKeyBindings.WEBVIEW_TOGGLE.matches(keyCode, scanCode)) {
            AgentKeyBindings.WEBVIEW_TOGGLE.consumeClick();
            manager.close();
            return true;
        }
        if (browser != null) {
            browser.sendKeyPress(keyCode, scanCode, modifiers);
            browser.setFocus(true);
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (browser != null) {
            browser.sendKeyRelease(keyCode, scanCode, modifiers);
            browser.setFocus(true);
        }
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (codePoint != 0 && browser != null) {
            browser.sendKeyTyped(codePoint, modifiers);
            browser.setFocus(true);
        }
        return super.charTyped(codePoint, modifiers);
    }

    private void resizeBrowser() {
        BridgeConfig config = BridgeConfig.CONFIG;
        int viewWidth = viewWidth();
        int viewHeight = viewHeight();
        boolean narrow = viewWidth < config.webviewNarrowThreshold.get();
        WebViewLayout effective = layout == WebViewLayout.PANEL && narrow ? WebViewLayout.FULL : layout;

        if (effective == WebViewLayout.FULL) {
            boundsX = 0;
            boundsY = 0;
            boundsWidth = viewWidth;
            boundsHeight = viewHeight;
        } else {
            int panelWidth = Math.min(config.webviewPanelWidth.get(), viewWidth * 60 / 100);
            panelWidth = Math.max(240, panelWidth);
            boundsX = viewWidth - panelWidth;
            boundsY = 8;
            boundsWidth = panelWidth;
            boundsHeight = viewHeight - 16;
        }

        closeHandleX = boundsX + boundsWidth - CLOSE_HANDLE_SIZE - 4;
        closeHandleY = boundsY + 4;

        if (browser != null) {
            browser.resize(boundsWidth, boundsHeight);
        }
    }

    private void drawStatus(GuiGraphics graphics) {
        String text;
        int color;
        switch (loadState) {
            case INIT:
                text = "正在初始化浏览器…";
                color = 0xFFD9DEE8;
                break;
            case LOADING:
                text = "正在加载本地页面…";
                color = 0xFFBFD7FF;
                break;
            case ERROR:
                text = "页面加载失败：" + loadMessage;
                color = 0xFFFF9B9B;
                break;
            case LOADED:
            default:
                return;
        }
        graphics.drawString(font(), text, boundsX + 8, boundsY + 8, color, false);
    }

    private Minecraft runtime() {
        return this.minecraft != null ? this.minecraft : Minecraft.getInstance();
    }

    private Font font() {
        Minecraft mc = runtime();
        return this.font != null ? this.font : (mc != null ? mc.font : null);
    }

    private int viewWidth() {
        Minecraft mc = runtime();
        if (this.width > 0) {
            return this.width;
        }
        return mc != null ? mc.getWindow().getGuiScaledWidth() : 854;
    }

    private int viewHeight() {
        Minecraft mc = runtime();
        if (this.height > 0) {
            return this.height;
        }
        return mc != null ? mc.getWindow().getGuiScaledHeight() : 480;
    }

    private boolean onCloseHandle(double mouseX, double mouseY) {
        return mouseX >= closeHandleX && mouseX < closeHandleX + CLOSE_HANDLE_SIZE
                && mouseY >= closeHandleY && mouseY < closeHandleY + CLOSE_HANDLE_SIZE;
    }

    private boolean inside(double mouseX, double mouseY) {
        return mouseX >= boundsX && mouseX < boundsX + boundsWidth
                && mouseY >= boundsY && mouseY < boundsY + boundsHeight;
    }

    private int localX(double mouseX) {
        return (int) Math.round(mouseX - boundsX);
    }

    private int localY(double mouseY) {
        return (int) Math.round(mouseY - boundsY);
    }
}
