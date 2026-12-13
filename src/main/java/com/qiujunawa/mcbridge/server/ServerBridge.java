package com.qiujunawa.mcbridge.server;

import com.qiujunawa.mcbridge.http.BridgeApi;
import com.qiujunawa.mcbridge.http.BridgeServer;
import com.qiujunawa.mcbridge.http.Json;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * Dedicated-server bridge implementation.
 *
 * <p>Provides server-side queries and command execution. Screenshots are unavailable on
 * a physical server because there is no framebuffer.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.DEDICATED_SERVER, bus = EventBusSubscriber.Bus.GAME)
public final class ServerBridge implements BridgeApi {

    private static volatile MinecraftServer server;

    private ServerBridge() {
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        server = event.getServer();
        BridgeServer.setApi(new ServerBridge());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        server = null;
    }

    @Override
    public String side() {
        return "server";
    }

    @Override
    public boolean available() {
        return server != null;
    }

    @Override
    public Map<String, Object> state() {
        return onServerThread(this::readState);
    }

    @Override
    public Map<String, Object> overlayState() {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", false);
        out.put("reason", "Dedicated server has no client UI overlays.");
        return out;
    }

    @Override
    public List<Map<String, Object>> players() {
        return onServerThread(this::readPlayers);
    }

    @Override
    public Object action(String action, Map<String, Object> args) throws Exception {
        return switch (action) {
            case "state" -> readState();
            case "players" -> readPlayers();
            case "command" -> doCommand(args);
            case "say" -> doSay(args);
            case "nearby_entities" -> readNearbyEntities(args);
            case "block_at" -> readBlockAt(args);
            default -> throw new IllegalArgumentException("Unknown action: " + action);
        };
    }

    @Override
    public Optional<byte[]> screenshot() {
        return Optional.empty();
    }

    private Map<String, Object> readState() {
        MinecraftServer mc = requireServer();
        ServerLevel level = mc.overworld();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("motd", mc.getMotd());
        out.put("dedicated", mc.isDedicatedServer());
        out.put("player_count", mc.getPlayerCount());
        out.put("players", readPlayers());
        out.put("level", Map.of(
                "dimension", level.dimension().location().toString(),
                "day_time", level.getDayTime()
        ));
        return out;
    }

    private List<Map<String, Object>> readPlayers() {
        MinecraftServer mc = requireServer();
        List<Map<String, Object>> players = new ArrayList<>();
        for (ServerPlayer player : mc.getPlayerList().getPlayers()) {
            players.add(playerInfo(player));
        }
        return players;
    }

    private Map<String, Object> playerInfo(ServerPlayer player) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", player.getName().getString());
        info.put("uuid", player.getUUID().toString());
        info.put("x", player.getX());
        info.put("y", player.getY());
        info.put("z", player.getZ());
        info.put("yaw", player.getYRot());
        info.put("pitch", player.getXRot());
        info.put("health", player.getHealth());
        info.put("max_health", player.getMaxHealth());
        info.put("food", player.getFoodData().getFoodLevel());
        info.put("dimension", player.level().dimension().location().toString());
        return info;
    }

    private Map<String, Object> doCommand(Map<String, Object> args) {
        MinecraftServer mc = requireServer();
        String command = Json.asString(args.get("command"), "").trim();
        if (command.startsWith("/")) {
            command = command.substring(1);
        }
        if (command.isEmpty()) {
            throw new IllegalArgumentException("command requires non-empty command text.");
        }
        String playerName = Json.asString(args.get("player"), "");
        ServerPlayer target = playerName.isEmpty() ? null : mc.getPlayerList().getPlayerByName(playerName);
        if (target == null && !playerName.isEmpty()) {
            throw new IllegalArgumentException("Player not found: " + playerName);
        }
        CommandSourceStack source = target != null ? target.createCommandSourceStack() : mc.createCommandSourceStack();
        mc.getCommands().performPrefixedCommand(source, command);
        return Map.of("executed", true, "command", command, "source", playerName.isEmpty() ? "console" : playerName);
    }

    private Map<String, Object> doSay(Map<String, Object> args) {
        MinecraftServer mc = requireServer();
        String message = Json.asString(args.get("message"), "").trim();
        if (message.isEmpty()) {
            throw new IllegalArgumentException("say requires non-empty message.");
        }
        mc.getCommands().performPrefixedCommand(mc.createCommandSourceStack(), "say " + message);
        return Map.of("broadcast", true, "message", message);
    }

    private List<Map<String, Object>> readNearbyEntities(Map<String, Object> args) {
        MinecraftServer mc = requireServer();
        ServerLevel level = mc.overworld();
        double radius = Json.asDouble(args.get("radius"), 16.0);
        String playerName = Json.asString(args.get("player"), "");
        ServerPlayer center = playerName.isEmpty() ? null : mc.getPlayerList().getPlayerByName(playerName);
        double centerX = center != null ? center.getX() : Json.asDouble(args.get("x"), 0.0);
        double centerY = center != null ? center.getY() : Json.asDouble(args.get("y"), 0.0);
        double centerZ = center != null ? center.getZ() : Json.asDouble(args.get("z"), 0.0);

        List<Map<String, Object>> entities = new ArrayList<>();
        double radiusSquared = radius * radius;
        for (Entity entity : level.getAllEntities()) {
            if (!entity.isAlive()) {
                continue;
            }
            double dx = entity.getX() - centerX;
            double dy = entity.getY() - centerY;
            double dz = entity.getZ() - centerZ;
            if (dx * dx + dy * dy + dz * dz > radiusSquared) {
                continue;
            }
            Map<String, Object> info = new LinkedHashMap<>();
            info.put("name", entity.getName().getString());
            info.put("type", entity.getType().toString());
            info.put("x", entity.getX());
            info.put("y", entity.getY());
            info.put("z", entity.getZ());
            if (entity instanceof LivingEntity living) {
                info.put("health", living.getHealth());
                info.put("max_health", living.getMaxHealth());
            }
            entities.add(info);
        }
        return entities;
    }

    private Map<String, Object> readBlockAt(Map<String, Object> args) {
        MinecraftServer mc = requireServer();
        int x = Json.asInt(args.get("x"), 0);
        int y = Json.asInt(args.get("y"), 0);
        int z = Json.asInt(args.get("z"), 0);
        ServerLevel level = mc.overworld();
        BlockPos pos = new BlockPos(x, y, z);
        BlockState state = level.getBlockState(pos);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", x);
        out.put("y", y);
        out.put("z", z);
        out.put("state", state.toString());
        out.put("block", state.getBlock().toString());
        return out;
    }

    private MinecraftServer requireServer() {
        MinecraftServer mc = server;
        if (mc == null) {
            throw new IllegalStateException("Server instance is unavailable.");
        }
        return mc;
    }

    private <T> T onServerThread(Supplier<T> supplier) {
        MinecraftServer mc = requireServer();
        CompletableFuture<T> future = new CompletableFuture<>();
        mc.execute(() -> {
            try {
                future.complete(supplier.get());
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });
        try {
            return future.get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            throw new IllegalStateException("Bridge action did not finish on the server thread: " + e.getMessage(), e);
        }
    }
}
