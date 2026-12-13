package com.qiujunawa.mcbridge.client;

import com.mojang.brigadier.arguments.StringArgumentType;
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

/**
 * Minimal in-game commands for approving external AOH plugin pairing requests.
 *
 * <p>All chat and bridge behavior lives in the AOH plugin panel; these commands only
 * expose a local approval path when the plugin cannot reach the config screen.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class BridgeCommands {

    private BridgeCommands() {
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        if (!FMLEnvironment.dist.isClient()) {
            return;
        }
        event.getDispatcher().register(Commands.literal("mcbridge")
                .then(Commands.literal("pair")
                        .executes(ctx -> pairStart(ctx.getSource()))
                        .then(Commands.literal("list").executes(ctx -> pairList(ctx.getSource())))
                        .then(Commands.literal("approve")
                                .then(Commands.argument("pairId", StringArgumentType.word())
                                        .executes(ctx -> pairApprove(ctx.getSource(), StringArgumentType.getString(ctx, "pairId")))))
                        .then(Commands.literal("reject")
                                .then(Commands.argument("pairId", StringArgumentType.word())
                                        .executes(ctx -> pairReject(ctx.getSource(), StringArgumentType.getString(ctx, "pairId"))))))
        );
    }

    private static int pairStart(CommandSourceStack source) {
        var started = BridgePairing.start(Map.of(
                "id", "aoh-mcbridge",
                "name", "AOH mcbridge",
                "capabilities", List.of(
                        "state", "players", "nearby_entities", "block_at",
                        "chat", "command", "look", "jump", "attack", "break_block", "use", "hotbar_slot"
                )
        ));
        feedback(source, "Pairing opened: pairId=" + started.get("pairId")
                + " expires=" + started.get("expiresAt"));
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
