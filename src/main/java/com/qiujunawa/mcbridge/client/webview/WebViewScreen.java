package com.qiujunawa.mcbridge.client.webview;

import com.cinemamod.mcef.MCEF;
import com.cinemamod.mcef.MCEFBrowser;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.config.BridgeConfig.WebViewLayout;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.network.chat.Component;

/** Screen that hosts one MCEF browser and forwards game input to it. */
public final class WebViewScreen extends Screen {

    private final WebViewManager manager;
    private final String session;
    private WebViewLayout layout;
    private MCEFBrowser browser;

    private int boundsX;
    private int boundsY;
    private int boundsWidth;
    private int boundsHeight;

    public WebViewScreen(WebViewManager manager, String session, WebViewLayout layout) {
        super(Component.literal("MC Bridge WebView"));
        this.manager = manager;
        this.session = session;
        this.layout = layout;
    }

    @Override
    protected void init() {
        super.init();
        if (browser == null) {
            if (!MCEF.isInitialized() && !MCEF.initialize()) {
                return;
            }
            String url = WebUrlBuilder.build(BridgeConfig.CONFIG, session, layout);
            browser = MCEF.createBrowser(url, BridgeConfig.CONFIG.webviewTransparent.get());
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

    public void closeBrowser() {
        if (browser != null) {
            browser.close();
            browser = null;
        }
        manager.onScreenClosed(this);
    }

    @Override
    public void onClose() {
        closeBrowser();
        super.onClose();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        if (browser == null) {
            return;
        }

        graphics.fill(boundsX, boundsY, boundsX + boundsWidth, boundsY + boundsHeight, 0xFF11151A);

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
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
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
        boolean narrow = this.width < config.webviewNarrowThreshold.get();
        WebViewLayout effective = layout == WebViewLayout.PANEL && narrow ? WebViewLayout.FULL : layout;

        if (effective == WebViewLayout.FULL) {
            boundsX = 0;
            boundsY = 0;
            boundsWidth = this.width;
            boundsHeight = this.height;
        } else {
            int panelWidth = Math.min(config.webviewPanelWidth.get(), this.width * 60 / 100);
            panelWidth = Math.max(240, panelWidth);
            boundsX = this.width - panelWidth;
            boundsY = 8;
            boundsWidth = panelWidth;
            boundsHeight = this.height - 16;
        }

        if (browser != null) {
            browser.resize(boundsWidth, boundsHeight);
        }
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
