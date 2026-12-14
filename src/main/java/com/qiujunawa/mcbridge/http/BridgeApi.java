package com.qiujunawa.mcbridge.http;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Bridge side provided by the client or dedicated server.
 *
 * <p>All game-touching calls must be scheduled onto the game thread by the
 * implementation. The HTTP layer only forwards the action name and arguments.</p>
 */
public interface BridgeApi {

    /** Human-readable side label, for example {@code client} or {@code server}. */
    String side();

    /** Whether the current game session is ready to answer queries. */
    boolean available();

    /** Snapshot of session, player, world and inventory. */
    Map<String, Object> state();

    /** Snapshot of non-chat client UI overlays, when available. */
    Map<String, Object> overlayState();

    /** Online players, when available. */
    List<Map<String, Object>> players();

    /** Execute one bridge action. Throws {@link Exception} for validation/execution failures. */
    Object action(String action, Map<String, Object> args) throws Exception;

    /** Client screenshot as PNG bytes, when this side can capture the framebuffer. */
    Optional<byte[]> screenshot();

    /** Client preview frame with scale/quality/format options, when this side can capture the framebuffer. */
    default Optional<byte[]> frame(Map<String, Object> args) {
        return Optional.empty();
    }
}
