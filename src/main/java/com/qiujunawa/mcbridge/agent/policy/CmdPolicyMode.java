package com.qiujunawa.mcbridge.agent.policy;

/** Command execution policy for the in-game agent. */
public enum CmdPolicyMode {
    /** Dangerous prefixes/keywords are rejected; other commands are allowed. */
    BLOCKLIST,
    /** Only commands or prefixes in the configured whitelist are allowed. */
    WHITELIST,
    /** No command filtering; audit logs still record the command and exit code. */
    UNRESTRICTED;

    public static CmdPolicyMode parse(String value, CmdPolicyMode fallback) {
        if (value == null) return fallback;
        return switch (value.trim().toLowerCase()) {
            case "blocklist", "blacklist", "denylist" -> BLOCKLIST;
            case "whitelist", "allowlist" -> WHITELIST;
            case "unrestricted", "none", "off" -> UNRESTRICTED;
            default -> fallback;
        };
    }
}
