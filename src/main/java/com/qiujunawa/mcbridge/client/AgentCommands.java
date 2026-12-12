package com.qiujunawa.mcbridge.client;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.qiujunawa.mcbridge.agent.AgentRuntime;
import com.qiujunawa.mcbridge.agent.policy.AccessMode;
import com.qiujunawa.mcbridge.agent.policy.CmdPolicyMode;
import com.qiujunawa.mcbridge.client.webview.WebViewManager;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.config.BridgeConfig.WebViewLayout;
import com.qiujunawa.mcbridge.http.BridgePairing;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.List;
import java.util.Map;

/** Client-side /ai command for the in-game agent. */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AgentCommands {

    private AgentCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        if (!FMLEnvironment.dist.isClient()) {
            return;
        }
        event.getDispatcher().register(build("ai"));
        event.getDispatcher().register(build("mcai"));
    }

    private static LiteralArgumentBuilder<CommandSourceStack> build(String rootName) {
        return Commands.literal(rootName)
                .then(Commands.literal("stop").executes(ctx -> stop(ctx.getSource())))
                .then(Commands.literal("status").executes(ctx -> status(ctx.getSource())))
                .then(Commands.literal("clear").executes(ctx -> clear(ctx.getSource())))
                .then(Commands.literal("toggle").executes(ctx -> toggle(ctx.getSource())))
                .then(Commands.literal("pair")
                        .executes(ctx -> pairStart(ctx.getSource()))
                        .then(Commands.literal("list").executes(ctx -> pairList(ctx.getSource())))
                        .then(Commands.literal("approve")
                                .then(Commands.argument("pairId", StringArgumentType.word())
                                        .executes(ctx -> pairApprove(ctx.getSource(), StringArgumentType.getString(ctx, "pairId")))))
                        .then(Commands.literal("reject")
                                .then(Commands.argument("pairId", StringArgumentType.word())
                                        .executes(ctx -> pairReject(ctx.getSource(), StringArgumentType.getString(ctx, "pairId"))))))
                .then(Commands.literal("web")
                        .then(Commands.literal("open").executes(ctx -> webOpen(ctx.getSource())))
                        .then(Commands.literal("close").executes(ctx -> webClose(ctx.getSource())))
                        .then(Commands.literal("toggle").executes(ctx -> webToggle(ctx.getSource())))
                        .then(Commands.literal("full").executes(ctx -> webLayout(ctx.getSource(), WebViewLayout.FULL)))
                        .then(Commands.literal("panel").executes(ctx -> webLayout(ctx.getSource(), WebViewLayout.PANEL)))
                        .then(Commands.literal("refresh").executes(ctx -> webRefresh(ctx.getSource()))))
                .then(Commands.literal("fs-mode")
                        .then(Commands.argument("mode", StringArgumentType.word())
                                .executes(ctx -> fsMode(ctx.getSource(), StringArgumentType.getString(ctx, "mode")))))
                .then(Commands.literal("cmd-mode")
                        .then(Commands.argument("mode", StringArgumentType.word())
                                .executes(ctx -> cmdMode(ctx.getSource(), StringArgumentType.getString(ctx, "mode")))))
                .then(Commands.argument("message", StringArgumentType.greedyString())
                        .executes(ctx -> submit(ctx.getSource(), StringArgumentType.getString(ctx, "message"))));
    }

    private static int submit(CommandSourceStack source, String message) {
        if (!BridgeConfig.CONFIG.agentEnabled.get()) {
            feedback(source, "Agent is disabled in mcbridge-common.toml.");
            return 0;
        }
        boolean started = AgentRuntime.get().submit(message);
        feedback(source, started ? "Agent task submitted." : "Agent is already running; wait or use /ai stop.");
        return started ? 1 : 0;
    }

    private static int stop(CommandSourceStack source) {
        AgentRuntime.get().stop();
        feedback(source, "Agent stop requested.");
        return 1;
    }

    private static int status(CommandSourceStack source) {
        AgentRuntime runtime = AgentRuntime.get();
        var status = runtime.status();
        feedback(source, "mcbridge Agent: state=" + status.get("state")
                + " model=" + status.get("model")
                + " source=" + status.get("source")
                + " messages=" + status.get("messageCount")
                + " tools=" + status.get("toolCalls")
                + " fs=" + status.get("fsMode")
                + " cmd=" + status.get("cmdMode"));
        String error = String.valueOf(status.get("lastError"));
        if (!error.isBlank() && !"null".equals(error)) {
            feedback(source, "Last error: " + error);
        }
        return 1;
    }

    private static int clear(CommandSourceStack source) {
        AgentRuntime.get().clear();
        feedback(source, "Agent conversation cleared.");
        return 1;
    }

    private static int toggle(CommandSourceStack source) {
        boolean next = !BridgeConfig.CONFIG.overlayVisible.get();
        BridgeConfig.CONFIG.overlayVisible.set(next);
        feedback(source, "Agent overlay " + (next ? "shown" : "hidden") + ".");
        return 1;
    }

    private static int webOpen(CommandSourceStack source) {
        WebViewManager.get().open();
        feedback(source, "Embedded webpage opened.");
        return 1;
    }

    private static int webClose(CommandSourceStack source) {
        WebViewManager.get().close();
        feedback(source, "Embedded webpage closed.");
        return 1;
    }

    private static int webToggle(CommandSourceStack source) {
        WebViewManager.get().toggle();
        feedback(source, "Embedded webpage toggled.");
        return 1;
    }

    private static int webLayout(CommandSourceStack source, WebViewLayout layout) {
        WebViewManager.get().setLayout(layout);
        feedback(source, "WebView layout: " + layout.name());
        return 1;
    }

    private static int webRefresh(CommandSourceStack source) {
        WebViewManager.get().refresh();
        feedback(source, "Embedded webpage refreshed.");
        return 1;
    }

    private static int fsMode(CommandSourceStack source, String mode) {
        AccessMode current = BridgeConfig.CONFIG.fsMode.get();
        AccessMode parsed = AccessMode.parse(mode, current);
        BridgeConfig.CONFIG.fsMode.set(parsed);
        feedback(source, "File access mode: " + parsed.name());
        return 1;
    }

    private static int cmdMode(CommandSourceStack source, String mode) {
        CmdPolicyMode current = BridgeConfig.CONFIG.cmdMode.get();
        CmdPolicyMode parsed = CmdPolicyMode.parse(mode, current);
        BridgeConfig.CONFIG.cmdMode.set(parsed);
        feedback(source, "CMD policy: " + parsed.name());
        return 1;
    }

    private static int pairStart(CommandSourceStack source) {
        var started = BridgePairing.start(Map.of(
                "id", "aoh-mcbridge",
                "name", "AOH mcbridge",
                "capabilities", List.of(
                        "host_fs", "host_cmd", "state", "players", "nearby_entities", "block_at",
                        "chat", "command", "look", "jump", "attack", "break_block", "use", "hotbar_slot"
                )
        ));
        feedback(source, "Pairing opened: pairId=" + started.get("pairId")
                + " expires=" + started.get("expiresAt"));
        WebViewManager.get().open();
        return 1;
    }

    private static int pairList(CommandSourceStack source) {
        var pending = BridgePairing.pendingSummaries();
        if (pending.isEmpty()) {
            feedback(source, "No pending pairing requests.");
            return 1;
        }
        for (var pair : pending) {
            feedback(source, "pair=" + pair.get("pairId")
                    + " plugin=" + pair.get("pluginName")
                    + " approved=" + pair.get("approved")
                    + " expires=" + pair.get("expiresAt"));
        }
        return 1;
    }

    private static int pairApprove(CommandSourceStack source, String pairId) {
        try {
            String code = BridgePairing.approve(pairId);
            feedback(source, "Pairing approved. Verification code: " + code);
            return 1;
        } catch (IllegalArgumentException e) {
            feedback(source, e.getMessage());
            return 0;
        }
    }

    private static int pairReject(CommandSourceStack source, String pairId) {
        BridgePairing.reject(pairId);
        feedback(source, "Pairing request rejected.");
        return 1;
    }

    private static void feedback(CommandSourceStack source, String message) {
        source.sendSuccess(() -> Component.literal(message), false);
    }
}
