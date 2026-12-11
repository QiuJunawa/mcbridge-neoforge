package com.qiujunawa.mcbridge.agent.policy;

/** File-system access mode for the in-game agent. */
public enum AccessMode {
    /** Writes and reads are confined to the configured workspace root. */
    WORKSPACE,
    /** Workspace may be written; paths outside the workspace are read-only. */
    READ_OUTSIDE,
    /** Absolute host paths may be read and written. */
    ABSOLUTE;

    public static AccessMode parse(String value, AccessMode fallback) {
        if (value == null) return fallback;
        return switch (value.trim().toLowerCase()) {
            case "workspace", "ws" -> WORKSPACE;
            case "read_outside", "read-outside", "readonly-outside", "ro" -> READ_OUTSIDE;
            case "absolute", "abs", "host" -> ABSOLUTE;
            default -> fallback;
        };
    }
}
