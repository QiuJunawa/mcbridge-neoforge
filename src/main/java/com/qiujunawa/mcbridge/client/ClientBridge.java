package com.qiujunawa.mcbridge.client;

import com.qiujunawa.mcbridge.chat.ClientUiCapture;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.BridgeApi;
import com.qiujunawa.mcbridge.http.BridgeServer;
import com.qiujunawa.mcbridge.http.Json;
import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.ClientHooks;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;


/**
 * Client-side bridge implementation.
 *
 * <p>All reads and actions are scheduled on the Minecraft render/game thread. The HTTP
 * worker thread only waits for the resulting snapshot or action result.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class ClientBridge implements BridgeApi {

    private ClientBridge() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        BridgeServer.setApi(new ClientBridge());
    }

    @Override
    public String side() {
        return "client";
    }

    @Override
    public boolean available() {
        Minecraft mc = Minecraft.getInstance();
        return mc != null && mc.player != null && mc.level != null;
    }

    @Override
    public Map<String, Object> state() {
        return onGameThread(this::readState);
    }

    @Override
    public Map<String, Object> overlayState() {
        return onGameThread(ClientUiCapture::snapshot);
    }

    @Override
    public List<Map<String, Object>> players() {
        return onGameThread(this::readPlayers);
    }

    @Override
    public Object action(String action, Map<String, Object> args) throws Exception {
        return switch (action) {
            case "state" -> readState();
            case "players" -> readPlayers();
            case "chat" -> doChat(args);
            case "command" -> doCommand(args);
            case "look" -> doLook(args);
            case "jump" -> doJump();
            case "attack" -> doAttack(args);
            case "break_block" -> doBreakBlock(args);
            case "use" -> doUse(args);
            case "hotbar_slot" -> doHotbarSlot(args);
            case "nearby_entities" -> readNearbyEntities(Json.asDouble(args.get("radius"), 16.0));
            case "block_at" -> readBlockAt(args);
            case "input_key" -> onGameThread(() -> doKey(args));
            case "input_type" -> onGameThread(() -> doType(args));
            case "input_mouse" -> onGameThread(() -> doMouse(args));
            case "input_look" -> onGameThread(() -> doLookDelta(args));
            default -> throw new IllegalArgumentException("Unknown action: " + action);
        };
    }

    @Override
    public Optional<byte[]> screenshot() {
        if (!available()) {
            return Optional.empty();
        }
        return Optional.ofNullable(onGameThread(this::readScreenshot));
    }

    @Override
    public Optional<byte[]> frame(Map<String, Object> args) {
        if (!available()) {
            return Optional.empty();
        }
        return Optional.ofNullable(onGameThread(() -> readFrame(args)));
    }

    private Map<String, Object> readState() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("available", false);
            out.put("reason", "No client world is loaded.");
            return out;
        }

        LocalPlayer player = mc.player;
        Level level = mc.level;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("player", playerInfo(player));
        out.put("level", levelInfo(level));
        out.put("inventory", inventoryInfo(player.getInventory()));
        out.put("target", targetInfo(mc.hitResult));
        return out;
    }

    private List<Map<String, Object>> readPlayers() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return List.of();
        }
        List<Map<String, Object>> players = new ArrayList<>();
        for (Entity entity : ((ClientLevel) mc.level).entitiesForRendering()) {
            if (entity instanceof LocalPlayer localPlayer) {
                players.add(playerInfo(localPlayer));
            }
        }
        return players;
    }

    private Map<String, Object> playerInfo(LocalPlayer player) {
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
        info.put("hotbar_slot", player.getInventory().selected);
        return info;
    }

    private Map<String, Object> levelInfo(Level level) {
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("dimension", level.dimension().location().toString());
        info.put("day_time", level.getDayTime());
        return info;
    }

    private List<Map<String, Object>> inventoryInfo(Inventory inventory) {
        List<Map<String, Object>> slots = new ArrayList<>();
        for (int i = 0; i < inventory.items.size(); i++) {
            ItemStack stack = inventory.items.get(i);
            if (stack.isEmpty()) {
                continue;
            }
            Map<String, Object> slot = new LinkedHashMap<>();
            slot.put("slot", i);
            slot.put("count", stack.getCount());
            slot.put("name", stack.getHoverName().getString());
            slots.add(slot);
        }
        return slots;
    }

    private Map<String, Object> targetInfo(HitResult hitResult) {
        Map<String, Object> info = new LinkedHashMap<>();
        if (hitResult == null) {
            info.put("type", "none");
            return info;
        }
        info.put("type", hitResult.getType().name());
        if (hitResult instanceof BlockHitResult blockHit) {
            info.put("x", blockHit.getBlockPos().getX());
            info.put("y", blockHit.getBlockPos().getY());
            info.put("z", blockHit.getBlockPos().getZ());
        } else if (hitResult instanceof EntityHitResult entityHit) {
            Entity entity = entityHit.getEntity();
            info.put("entity", entity.getName().getString());
            info.put("x", entity.getX());
            info.put("y", entity.getY());
            info.put("z", entity.getZ());
        }
        return info;
    }

    private List<Map<String, Object>> readNearbyEntities(double radius) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            return List.of();
        }
        LocalPlayer player = mc.player;
        List<Map<String, Object>> entities = new ArrayList<>();
        double radiusSquared = radius * radius;
        for (Entity entity : ((ClientLevel) mc.level).entitiesForRendering()) {
            if (entity == player) {
                continue;
            }
            if (!entity.isAlive()) {
                continue;
            }
            if (entity.distanceToSqr(player) > radiusSquared) {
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
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.level == null) {
            throw new IllegalStateException("No client world is loaded.");
        }
        BlockPos pos;
        if (args.containsKey("x") && args.containsKey("y") && args.containsKey("z")) {
            pos = new BlockPos(
                    Json.asInt(args.get("x"), 0),
                    Json.asInt(args.get("y"), 0),
                    Json.asInt(args.get("z"), 0)
            );
        } else if (mc.hitResult instanceof BlockHitResult blockHit) {
            pos = blockHit.getBlockPos();
        } else {
            throw new IllegalArgumentException("Provide x/y/z or look at a block.");
        }
        BlockState state = mc.level.getBlockState(pos);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", pos.getX());
        out.put("y", pos.getY());
        out.put("z", pos.getZ());
        out.put("state", state.toString());
        out.put("block", state.getBlock().toString());
        return out;
    }

    private Map<String, Object> doChat(Map<String, Object> args) {
        String message = Json.asString(args.get("message"), "").trim();
        if (message.isEmpty()) {
            throw new IllegalArgumentException("chat requires non-empty message.");
        }
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) {
            throw new IllegalStateException("Not connected to a world.");
        }
        connection.sendChat(message);
        return Map.of("sent", true, "message", message);
    }

    private Map<String, Object> doCommand(Map<String, Object> args) {
        String command = Json.asString(args.get("command"), "").trim();
        if (command.isEmpty()) {
            throw new IllegalArgumentException("command requires non-empty command text.");
        }
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        if (connection == null) {
            throw new IllegalStateException("Not connected to a world.");
        }
        connection.sendCommand(command.startsWith("/") ? command.substring(1) : command);
        return Map.of("sent", true, "command", command);
    }

    private Map<String, Object> doLook(Map<String, Object> args) {
        LocalPlayer player = requirePlayer();
        double yaw = Json.asDouble(args.get("yaw"), player.getYRot());
        double pitch = Json.asDouble(args.get("pitch"), player.getXRot());
        player.setYRot((float) yaw);
        player.setXRot((float) pitch);
        return Map.of("yaw", yaw, "pitch", pitch);
    }

    private Map<String, Object> doJump() {
        LocalPlayer player = requirePlayer();
        player.jumpFromGround();
        return Map.of("jumped", true);
    }

    private Map<String, Object> doAttack(Map<String, Object> args) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = requirePlayer();
        MultiPlayerGameMode gameMode = mc.gameMode;
        if (gameMode == null || mc.level == null) {
            throw new IllegalStateException("Client game mode or level is unavailable.");
        }

        Entity target = null;
        if (mc.hitResult instanceof EntityHitResult entityHit) {
            target = entityHit.getEntity();
        }
        if (target == null) {
            double radius = Json.asDouble(args.get("radius"), 8.0);
            double bestDistance = radius * radius;
            for (Entity entity : ((ClientLevel) mc.level).entitiesForRendering()) {
                if (entity == player || !entity.isAlive()) {
                    continue;
                }
                double distance = entity.distanceToSqr(player);
                if (distance < bestDistance) {
                    bestDistance = distance;
                    target = entity;
                }
            }
        }
        if (target == null) {
            throw new IllegalArgumentException("No attackable entity under the crosshair or within radius.");
        }
        gameMode.attack(player, target);
        return Map.of("attacked", true, "target", target.getName().getString());
    }

    private Map<String, Object> doBreakBlock(Map<String, Object> args) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = requirePlayer();
        MultiPlayerGameMode gameMode = mc.gameMode;
        if (gameMode == null || mc.level == null) {
            throw new IllegalStateException("Client game mode or level is unavailable.");
        }

        BlockPos pos;
        Direction direction;
        if (args.containsKey("x") && args.containsKey("y") && args.containsKey("z")) {
            pos = new BlockPos(
                    Json.asInt(args.get("x"), 0),
                    Json.asInt(args.get("y"), 0),
                    Json.asInt(args.get("z"), 0)
            );
            direction = Direction.UP;
        } else if (mc.hitResult instanceof BlockHitResult blockHit) {
            pos = blockHit.getBlockPos();
            direction = blockHit.getDirection();
        } else {
            throw new IllegalArgumentException("Look at a block or provide x/y/z.");
        }

        double reachSquared = 5.0 * 5.0;
        double centerX = pos.getX() + 0.5;
        double centerY = pos.getY() + 0.5;
        double centerZ = pos.getZ() + 0.5;
        if (player.distanceToSqr(centerX, centerY, centerZ) > reachSquared) {
            throw new IllegalArgumentException("Target block is outside reach distance.");
        }

        BlockState state = mc.level.getBlockState(pos);
        if (state.isAir()) {
            return Map.of(
                    "broken", false,
                    "destroying", false,
                    "retry", false,
                    "reason", "target block is air",
                    "x", pos.getX(),
                    "y", pos.getY(),
                    "z", pos.getZ()
            );
        }

        boolean started = gameMode.startDestroyBlock(pos, direction);
        boolean continued = gameMode.continueDestroyBlock(pos, direction);
        boolean broken = mc.level.getBlockState(pos).isAir();
        boolean destroying = gameMode.isDestroying() && !broken;

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("broken", broken);
        out.put("destroying", destroying);
        out.put("retry", !broken);
        out.put("started", started);
        out.put("continued", continued);
        out.put("stage", gameMode.getDestroyStage());
        out.put("x", pos.getX());
        out.put("y", pos.getY());
        out.put("z", pos.getZ());
        out.put("direction", direction.name());
        out.put("block", state.toString());
        return out;
    }

    private Map<String, Object> doUse(Map<String, Object> args) {
        Minecraft mc = Minecraft.getInstance();
        LocalPlayer player = requirePlayer();
        MultiPlayerGameMode gameMode = mc.gameMode;
        if (gameMode == null) {
            throw new IllegalStateException("Client game mode is unavailable.");
        }
        if (mc.hitResult instanceof BlockHitResult blockHit) {
            gameMode.useItemOn(player, InteractionHand.MAIN_HAND, blockHit);
            return Map.of("used", true, "target", "block");
        }
        gameMode.useItem(player, InteractionHand.MAIN_HAND);
        return Map.of("used", true, "target", "item");
    }

    private Map<String, Object> doHotbarSlot(Map<String, Object> args) {
        LocalPlayer player = requirePlayer();
        int slot = Json.asInt(args.get("slot"), -1);
        if (slot < 0 || slot > 8) {
            throw new IllegalArgumentException("hotbar_slot must be between 0 and 8.");
        }
        Inventory inventory = player.getInventory();
        inventory.pickSlot(slot);
        return Map.of("hotbar_slot", slot);
    }

    private static final int GLFW_PRESS = 1;
    private static final int GLFW_RELEASE = 0;

    private Map<String, Object> doKey(Map<String, Object> args) {
        if (!BridgeConfig.CONFIG.remoteInputEnabled.get()) {
            throw new IllegalStateException("Remote input injection is disabled in the bridge config.");
        }
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            throw new IllegalStateException("Minecraft instance is unavailable.");
        }
        String key = Json.asString(args.get("key"), "").toLowerCase(java.util.Locale.ROOT);
        String state = Json.asString(args.get("state"), "tap").toLowerCase(java.util.Locale.ROOT);
        int modifiers = Json.asInt(args.get("modifiers"), 0);
        if (key.isEmpty()) {
            throw new IllegalArgumentException("key is required.");
        }
        boolean tap = "tap".equals(state);
        boolean down = "down".equals(state) || tap;
        boolean up = "up".equals(state) || tap;

        KeyMapping mapping = actionMapping(key);
        if (mapping != null) {
            if (!BridgeConfig.CONFIG.hostAccessEnabled.get() || !BridgeConfig.CONFIG.gameActionEnabled.get()) {
                throw new IllegalStateException("Game action input is disabled by host access settings.");
            }
            int glfwKey = mapping.getKey().getValue();
            if (down) {
                dispatchKey(glfwKey, 0, GLFW_PRESS, modifiers);
            }
            if (up) {
                dispatchKey(glfwKey, 0, GLFW_RELEASE, modifiers);
            }
            return Map.of("key", key, "state", state, "bound", true);
        }

        int code = resolveKeyCode(key);
        if (code < 0) {
            throw new IllegalArgumentException("Unknown key: " + key);
        }
        char c = printableChar(key);
        if (down) {
            dispatchKey(code, 0, GLFW_PRESS, modifiers);
            Screen screen = mc.screen;
            if (c != 0 && screen != null) {
                screen.charTyped(c, modifiers);
            }
        }
        if (up) {
            dispatchKey(code, 0, GLFW_RELEASE, modifiers);
        }
        return Map.of("key", key, "state", state, "bound", false, "screen", mc.screen != null);
    }

    private Map<String, Object> doMouse(Map<String, Object> args) {
        if (!BridgeConfig.CONFIG.remoteInputEnabled.get()) {
            throw new IllegalStateException("Remote input injection is disabled in the bridge config.");
        }
        if (!BridgeConfig.CONFIG.hostAccessEnabled.get() || !BridgeConfig.CONFIG.gameActionEnabled.get()) {
            throw new IllegalStateException("Game action input is disabled by host access settings.");
        }
        int button = Json.asInt(args.get("button"), -1);
        if (button < 0 || button > 2) {
            throw new IllegalArgumentException("button must be 0 (left), 1 (right) or 2 (middle).");
        }
        String state = Json.asString(args.get("state"), "tap").toLowerCase(java.util.Locale.ROOT);
        int modifiers = Json.asInt(args.get("modifiers"), 0);
        boolean tap = "tap".equals(state);
        boolean down = "down".equals(state) || tap;
        boolean up = "up".equals(state) || tap;
        if (down) {
            dispatchMouseButton(button, GLFW_PRESS, modifiers);
        }
        if (up) {
            dispatchMouseButton(button, GLFW_RELEASE, modifiers);
        }
        return Map.of("button", button, "state", state);
    }

    private Map<String, Object> doLookDelta(Map<String, Object> args) {
        if (!BridgeConfig.CONFIG.remoteInputEnabled.get()) {
            throw new IllegalStateException("Remote input injection is disabled in the bridge config.");
        }
        double dx = Json.asDouble(args.get("dx"), 0.0);
        double dy = Json.asDouble(args.get("dy"), 0.0);
        if (dx == 0.0 && dy == 0.0) {
            return Map.of("dx", 0.0, "dy", 0.0);
        }
        dispatchLook(dx, dy);
        return Map.of("dx", dx, "dy", dy);
    }

    private Map<String, Object> doType(Map<String, Object> args) {
        if (!BridgeConfig.CONFIG.remoteInputEnabled.get()) {
            throw new IllegalStateException("Remote input injection is disabled in the bridge config.");
        }
        Minecraft mc = Minecraft.getInstance();
        Screen screen = mc.screen;
        if (screen == null) {
            throw new IllegalStateException("No focused screen to type into.");
        }
        String text = Json.asString(args.get("text"), "");
        int typed = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                dispatchKey(257, 0, GLFW_PRESS, 0);
                dispatchKey(257, 0, GLFW_RELEASE, 0);
            } else {
                screen.charTyped(c, 0);
                typed++;
            }
        }
        return Map.of("typed", typed, "text", text);
    }

    /**
     * Dispatch a keyboard event through the in-game pipeline: NeoForge input
     * event first, then vanilla screen/key-mapping distribution. No OS-level
     * injection is involved.
     */
    private void dispatchKey(int glfwKey, int scanCode, int action, int modifiers) {
        Minecraft mc = Minecraft.getInstance();
        long window = mc.getWindow().getWindow();
        ClientHooks.onKeyInput(glfwKey, scanCode, action, modifiers);
        mc.keyboardHandler.keyPress(window, glfwKey, scanCode, action, modifiers);
    }

    private void dispatchMouseButton(int button, int action, int modifiers) {
        Minecraft mc = Minecraft.getInstance();
        long window = mc.getWindow().getWindow();
        if (!ClientHooks.onMouseButtonPre(button, action, modifiers)) {
            mc.mouseHandler.onPress(window, button, action, modifiers);
        }
        ClientHooks.onMouseButtonPost(button, action, modifiers);
    }

    private void dispatchLook(double dx, double dy) {
        Minecraft mc = Minecraft.getInstance();
        long window = mc.getWindow().getWindow();
        mc.mouseHandler.onMove(window, mc.mouseHandler.xpos() + dx, mc.mouseHandler.ypos() + dy);
    }

    private KeyMapping actionMapping(String name) {
        Options options = Minecraft.getInstance().options;
        return switch (name) {
            case "forward" -> options.keyUp;
            case "back" -> options.keyDown;
            case "left" -> options.keyLeft;
            case "right" -> options.keyRight;
            case "jump" -> options.keyJump;
            case "sneak" -> options.keyShift;
            case "sprint" -> options.keySprint;
            case "attack" -> options.keyAttack;
            case "use" -> options.keyUse;
            case "inventory" -> options.keyInventory;
            case "drop" -> options.keyDrop;
            case "chat" -> options.keyChat;
            case "command" -> options.keyCommand;
            case "pick_item" -> options.keyPickItem;
            case "swap_offhand" -> options.keySwapOffhand;
            case "player_list" -> options.keyPlayerList;
            case "toggle_perspective" -> options.keyTogglePerspective;
            case "fullscreen" -> options.keyFullscreen;
            default -> null;
        };
    }

    private int resolveKeyCode(String key) {
        int mapped = glfwKeyCode(key);
        if (mapped >= 0) {
            return mapped;
        }
        if (key.length() == 1) {
            char c = key.charAt(0);
            if (c >= 'a' && c <= 'z') {
                return 65 + (c - 'a');
            }
            if (c >= 'A' && c <= 'Z') {
                return 65 + (c - 'A');
            }
            if (c >= '0' && c <= '9') {
                return 48 + (c - '0');
            }
        }
        return -1;
    }

    private char printableChar(String key) {
        if (key.length() == 1) {
            char c = key.charAt(0);
            if ((c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')) {
                return c;
            }
            if (c >= 'A' && c <= 'Z') {
                return Character.toLowerCase(c);
            }
        }
        return 0;
    }

    private int glfwKeyCode(String key) {
        return switch (key) {
            case "escape" -> 256;
            case "tab" -> 258;
            case "enter" -> 257;
            case "backspace" -> 259;
            case "space" -> 32;
            case "left_shift" -> 340;
            case "right_shift" -> 344;
            case "left_ctrl" -> 341;
            case "right_ctrl" -> 345;
            case "left_alt" -> 342;
            case "right_alt" -> 346;
            case "left" -> 263;
            case "right" -> 262;
            case "up" -> 265;
            case "down" -> 264;
            case "caps_lock" -> 280;
            default -> -1;
        };
    }

    private byte[] readScreenshot() throws IOException {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            throw new IllegalStateException("No client world is loaded.");
        }
        NativeImage image = Screenshot.takeScreenshot(mc.getMainRenderTarget());
        try {
            return image.asByteArray();
        } finally {
            image.close();
        }
    }

    private byte[] readFrame(Map<String, Object> args) throws IOException {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null) {
            throw new IllegalStateException("No client world is loaded.");
        }
        double scale = Json.asDouble(args.get("scale"), BridgeConfig.CONFIG.frameScale.get());
        scale = Math.max(0.25, Math.min(1.0, scale));
        double quality = Json.asDouble(args.get("quality"), BridgeConfig.CONFIG.frameJpegQuality.get());
        quality = Math.max(0.3, Math.min(0.95, quality));
        String format = Json.asString(args.get("format"), "jpeg").toLowerCase(java.util.Locale.ROOT);

        NativeImage shot = Screenshot.takeScreenshot(mc.getMainRenderTarget());
        try (shot) {
            NativeImage scaled = scaleImage(shot, scale);
            try (scaled) {
                BufferedImage buffered = toBufferedImage(scaled);
                if ("png".equals(format)) {
                    ByteArrayOutputStream out = new ByteArrayOutputStream();
                    ImageIO.write(buffered, "png", out);
                    return out.toByteArray();
                }
                return encodeJpeg(buffered, quality);
            }
        }
    }

    private NativeImage scaleImage(NativeImage src, double scale) {
        int width = Math.max(1, (int) Math.round(src.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(src.getHeight() * scale));
        NativeImage out = new NativeImage(width, height, true);
        for (int y = 0; y < height; y++) {
            int sy = Math.min(src.getHeight() - 1, (int) (y * src.getHeight() / (double) height));
            for (int x = 0; x < width; x++) {
                int sx = Math.min(src.getWidth() - 1, (int) (x * src.getWidth() / (double) width));
                out.setPixelRGBA(x, y, src.getPixelRGBA(sx, sy));
            }
        }
        return out;
    }

    private BufferedImage toBufferedImage(NativeImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        BufferedImage buffered = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                buffered.setRGB(x, y, image.getPixelRGBA(x, y));
            }
        }
        return buffered;
    }

    private byte[] encodeJpeg(BufferedImage image, double quality) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        try {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality((float) quality);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            writer.setOutput(ImageIO.createImageOutputStream(out));
            writer.write(null, new IIOImage(image, null, null), param);
            return out.toByteArray();
        } finally {
            writer.dispose();
        }
    }

    private LocalPlayer requirePlayer() {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null) {
            throw new IllegalStateException("No local player is available.");
        }
        return mc.player;
    }


    private <T> T onGameThread(CheckedSupplier<T> supplier) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null) {
            throw new IllegalStateException("Minecraft instance is unavailable.");
        }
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
            throw new IllegalStateException("Bridge action did not finish on the game thread: " + e.getMessage(), e);
        }
    }

    @FunctionalInterface
    private interface CheckedSupplier<T> {
        T get() throws Exception;
    }
}
