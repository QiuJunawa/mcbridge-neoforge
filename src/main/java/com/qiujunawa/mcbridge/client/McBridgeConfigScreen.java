package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.agent.AgentTool;
import com.qiujunawa.mcbridge.agent.AgentToolRegistry;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.common.ModConfigSpec;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Six-entry configuration screen matching the hand-drawn sketch.
 *
 * <p>Tool switches live in the sixth entry. Disabled tool definitions are still kept in
 * the model request; only execution is blocked.</p>
 */
public final class McBridgeConfigScreen extends Screen {

    private enum Category {
        BRIDGE("1 总开关"),
        HOST("2 真机权限"),
        NETWORK("3 CORS / 桥接"),
        GAME("4 游戏操作"),
        POSITION("5 悬挂位置"),
        TOOLS("6 工具开关");

        private final String label;

        Category(String label) {
            this.label = label;
        }

        String label() {
            return label;
        }
    }

    private sealed interface ToolRow permits ToolRow.Header, ToolRow.Tool {
        record Header(String group, String label) implements ToolRow {
        }

        record Tool(AgentTool tool) implements ToolRow {
        }
    }

    private static final int SIDE_X = 16;
    private static final int SIDE_WIDTH = 150;
    private static final int CONTENT_X = 186;
    private static final int ROW_HEIGHT = 20;
    private static final int ROW_GAP = 4;

    private static final int TOOL_TOP = 48;
    private static final int TOOL_BOTTOM_PAD = 42;
    private static final int ROW_HEADER_HEIGHT = 16;

    private final Screen previous;
    private Category category = Category.BRIDGE;
    private List<ToolRow> toolRows = List.of();
    private int toolContentHeight;
    private int toolScroll;

    public McBridgeConfigScreen(Screen previous) {
        super(Component.literal("MC Bridge 配置"));
        this.previous = previous;
    }

    @Override
    protected void init() {
        super.init();
        rebuild();
    }

    private void rebuild() {
        clearWidgets();
        addCategoryButtons();
        addCategoryContent();
    }

    private void addCategoryButtons() {
        int y = 24;
        for (Category entry : Category.values()) {
            Button button = Button.builder(Component.literal(entry.label()), b -> {
                category = entry;
                toolScroll = 0;
                rebuild();
            }).bounds(SIDE_X, y, SIDE_WIDTH, ROW_HEIGHT).build();
            addRenderableWidget(button);
            y += ROW_HEIGHT + ROW_GAP;
        }

        Button back = Button.builder(Component.literal("返回"), b -> onClose())
                .bounds(SIDE_X, height - 34, SIDE_WIDTH, ROW_HEIGHT).build();
        addRenderableWidget(back);
    }

    private void addCategoryContent() {
        BridgeConfig config = BridgeConfig.CONFIG;
        int contentWidth = Math.max(120, width - CONTENT_X - 16);
        int y = 48;

        switch (category) {
            case BRIDGE -> {
                boolButton("桥接 HTTP 服务", config.enabled.get(), CONTENT_X, y, contentWidth, () -> config.enabled.set(!config.enabled.get()));
                y += ROW_HEIGHT + ROW_GAP;
                boolButton("游戏内 Agent", config.agentEnabled.get(), CONTENT_X, y, contentWidth, () -> config.agentEnabled.set(!config.agentEnabled.get()));
                y += ROW_HEIGHT + ROW_GAP;
                boolButton("HUD 叠加层显示", config.overlayVisible.get(), CONTENT_X, y, contentWidth, () -> config.overlayVisible.set(!config.overlayVisible.get()));
                y += ROW_HEIGHT + ROW_GAP;
                boolButton("内嵌网页视图", config.webviewEnabled.get(), CONTENT_X, y, contentWidth, () -> config.webviewEnabled.set(!config.webviewEnabled.get()));
            }
            case HOST -> {
                boolButton("真机访问总权限", config.hostAccessEnabled.get(), CONTENT_X, y, contentWidth, () -> config.hostAccessEnabled.set(!config.hostAccessEnabled.get()));
                y += ROW_HEIGHT + ROW_GAP;
                cycleButton("文件权限", config.fsMode, CONTENT_X, y, contentWidth);
                y += ROW_HEIGHT + ROW_GAP;
                cycleButton("CMD 策略", config.cmdMode, CONTENT_X, y, contentWidth);
            }
            case NETWORK -> {
                boolButton("允许浏览器 CORS", config.allowCors.get(), CONTENT_X, y, contentWidth, () -> config.allowCors.set(!config.allowCors.get()));
                y += ROW_HEIGHT + ROW_GAP;
                cycleButton("绑定模式", config.bindMode, CONTENT_X, y, contentWidth);
            }
            case GAME -> {
                boolButton("游戏动作工具", config.gameActionEnabled.get(), CONTENT_X, y, contentWidth, () -> config.gameActionEnabled.set(!config.gameActionEnabled.get()));
            }
            case POSITION -> {
                cycleButton("锚点位置", config.overlayAnchor, CONTENT_X, y, contentWidth);
                y += ROW_HEIGHT + ROW_GAP;
                offsetButton(config.overlayOffsetX, CONTENT_X, y, contentWidth);
                y += ROW_HEIGHT + ROW_GAP;
                offsetButton(config.overlayOffsetY, CONTENT_X, y, contentWidth);
                y += ROW_HEIGHT + ROW_GAP;
                boolButton("收起 HUD", config.overlayCollapsed.get(), CONTENT_X, y, contentWidth, () -> config.overlayCollapsed.set(!config.overlayCollapsed.get()));
            }
            case TOOLS -> addToolRows(contentWidth);
        }
    }

    private void addToolRows(int contentWidth) {
        AgentToolRegistry registry = AgentRuntime.get().tools();
        Map<String, List<AgentTool>> byGroup = new LinkedHashMap<>();
        List<String> groupOrder = List.of("file", "cmd", "game_query", "game_action", "other");
        for (String group : groupOrder) {
            byGroup.put(group, new ArrayList<>());
        }
        for (AgentTool tool : registry.allTools()) {
            byGroup.computeIfAbsent(AgentToolRegistry.groupOf(tool), key -> new ArrayList<>()).add(tool);
        }

        List<ToolRow> rows = new ArrayList<>();
        int height = 0;
        for (String group : groupOrder) {
            List<AgentTool> tools = byGroup.get(group);
            if (tools.isEmpty()) {
                continue;
            }
            rows.add(new ToolRow.Header(group, groupLabel(group)));
            height += ROW_HEADER_HEIGHT + ROW_GAP;
            for (AgentTool tool : tools) {
                rows.add(new ToolRow.Tool(tool));
                height += ROW_HEIGHT + ROW_GAP;
            }
            height += ROW_GAP;
        }
        toolRows = List.copyOf(rows);
        toolContentHeight = height;
    }

    private static String groupLabel(String group) {
        return switch (group) {
            case "file" -> "文件";
            case "cmd" -> "终端";
            case "game_query" -> "游戏查询";
            case "game_action" -> "游戏动作";
            default -> "其他";
        };
    }

    private void renderToolRows(GuiGraphics graphics, int mouseX, int mouseY, int contentWidth) {
        int top = TOOL_TOP;
        int bottom = height - TOOL_BOTTOM_PAD;
        int viewport = Math.max(10, bottom - top);
        int maxScroll = Math.max(0, toolContentHeight - viewport);
        toolScroll = clamp(toolScroll, 0, maxScroll);

        int y = top - toolScroll;
        graphics.enableScissor(CONTENT_X - 10, top, width - 16, bottom);
        for (ToolRow row : toolRows) {
            int rowHeight = rowHeight(row);
            if (y + rowHeight >= top && y <= bottom) {
                if (row instanceof ToolRow.Header header) {
                    graphics.drawString(font, Component.literal(header.label() + " · " + header.group()),
                            CONTENT_X, y + 4, 0xFF9FB4C4, false);
                } else if (row instanceof ToolRow.Tool toolRow) {
                    AgentTool tool = toolRow.tool();
                    boolean enabled = AgentRuntime.get().tools().isEnabled(tool);
                    boolean hover = mouseX >= CONTENT_X && mouseX <= CONTENT_X + contentWidth
                            && mouseY >= y && mouseY <= y + ROW_HEIGHT;
                    graphics.fill(CONTENT_X, y, CONTENT_X + contentWidth, y + ROW_HEIGHT,
                            hover ? 0xFF263143 : 0xFF1A2029);
                    String label = (enabled ? "[可用] " : "[禁用] ") + tool.name();
                    graphics.drawString(font, Component.literal(label), CONTENT_X + 4, y + 6,
                            enabled ? 0xFFE8F0E8 : 0xFF8B95A5, false);
                }
            }
            y += rowHeight;
        }
        graphics.disableScissor();

        if (maxScroll > 0) {
            int barX = width - 12;
            int thumbHeight = Math.max(20, viewport * viewport / toolContentHeight);
            int thumbY = top + (int) ((double) toolScroll / maxScroll * (viewport - thumbHeight));
            graphics.fill(barX, top, barX + 4, bottom, 0x3311151A);
            graphics.fill(barX, thumbY, barX + 4, thumbY + thumbHeight, 0xFF5B9BD5);
        }
    }

    private boolean clickToolRow(double mouseY) {
        int top = TOOL_TOP;
        int y = top - toolScroll;
        for (ToolRow row : toolRows) {
            int rowHeight = rowHeight(row);
            if (row instanceof ToolRow.Tool toolRow && mouseY >= y && mouseY <= y + rowHeight) {
                toggleTool(toolRow.tool().name());
                return true;
            }
            y += rowHeight;
        }
        return false;
    }

    private static int rowHeight(ToolRow row) {
        return row instanceof ToolRow.Header ? ROW_HEADER_HEIGHT + ROW_GAP : ROW_HEIGHT + ROW_GAP;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (category == Category.TOOLS && mouseX >= CONTENT_X && clickToolRow(mouseY)) {
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (category == Category.TOOLS) {
            toolScroll = clamp(toolScroll - (int) Math.round(scrollY * 24), 0,
                    Math.max(0, toolContentHeight - Math.max(10, height - TOOL_BOTTOM_PAD - TOOL_TOP)));
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void toggleTool(String toolName) {
        BridgeConfig config = BridgeConfig.CONFIG;
        List<String> disabled = new ArrayList<>(config.disabledTools.get());
        if (disabled.contains(toolName)) {
            disabled.remove(toolName);
        } else {
            disabled.add(toolName);
        }
        config.disabledTools.set(disabled);
        AgentRuntime.get().onToolsConfigChanged();
        rebuild();
    }

    private void boolButton(String label, boolean value, int x, int y, int width, Runnable onChange) {
        Button button = Button.builder(Component.literal((value ? "[开] " : "[关] ") + label), b -> onChange.run())
                .bounds(x, y, width, ROW_HEIGHT).build();
        addRenderableWidget(button);
    }

    private <E extends Enum<E>> void cycleButton(String label, ModConfigSpec.EnumValue<E> value, int x, int y, int width) {
        E[] constants = value.get().getDeclaringClass().getEnumConstants();
        int current = Arrays.asList(constants).indexOf(value.get());
        E next = constants[(current + 1) % constants.length];
        Button button = Button.builder(Component.literal(label + "：" + value.get().name()), b -> value.set(next))
                .bounds(x, y, width, ROW_HEIGHT).build();
        addRenderableWidget(button);
    }

    private void offsetButton(ModConfigSpec.IntValue value, int x, int y, int width) {
        int step = 8;
        int half = Math.max(60, (width - 12) / 2);
        Button decrease = Button.builder(Component.literal("-"), b -> value.set(clampOffset(value.get() - step)))
                .bounds(x, y, half, ROW_HEIGHT).build();
        Button increase = Button.builder(Component.literal("+ 偏移：" + value.get()), b -> value.set(clampOffset(value.get() + step)))
                .bounds(x + half + 12, y, width - half - 12, ROW_HEIGHT).build();
        addRenderableWidget(decrease);
        addRenderableWidget(increase);
    }

    private static int clampOffset(int value) {
        return Math.max(0, Math.min(4096, value));
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.fill(CONTENT_X - 10, 16, width - 16, height - 16, 0x8011151A);
        graphics.drawString(font, title, CONTENT_X, 24, 0xFFE8F0E8, false);
        renderInfoLines(graphics);
        if (category == Category.TOOLS) {
            int contentWidth = Math.max(120, width - CONTENT_X - 16);
            renderToolRows(graphics, mouseX, mouseY, contentWidth);
        }
    }

    private void renderInfoLines(GuiGraphics graphics) {
        BridgeConfig config = BridgeConfig.CONFIG;
        int y = height - 30;
        switch (category) {
            case HOST -> addLine(graphics, "工作区：" + config.workspaceRoot.get(), y);
            case NETWORK -> addLine(graphics, "端口：" + config.port.get() + "；本地桥接 CORS 不转发外部 API。", y);
            case GAME -> addLine(graphics, "查询类工具不在此开关内；真机总权限控制全部本机能力。", y);
            case TOOLS -> addLine(graphics, "禁用工具仍保留在请求工具列表中，仅禁止执行。", y);
            default -> {
            }
        }
    }

    private void addLine(GuiGraphics graphics, String text, int y) {
        graphics.drawString(font, Component.literal(text), CONTENT_X, y, 0xFF9FB4C4, false);
    }

    @Override
    public void onClose() {
        if (minecraft != null) {
            minecraft.setScreen(previous);
        }
    }
}
