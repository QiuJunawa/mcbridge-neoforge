package com.qiujunawa.mcbridge.client.webview;

import com.qiujunawa.mcbridge.McBridge;
import com.qiujunawa.mcbridge.config.BridgeConfig;
import com.qiujunawa.mcbridge.http.BridgePairing;
import com.qiujunawa.mcbridge.config.BridgeConfig.WebViewLayout;

import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/** Builds the AOH URL opened inside the Minecraft client. */
public final class WebUrlBuilder {

    private WebUrlBuilder() {
    }

    public static String build(BridgeConfig config, String session, WebViewLayout layout) {
        String base = config.webviewUrl.get().trim();
        if (base.isEmpty() || "local".equalsIgnoreCase(base) || "local://".equalsIgnoreCase(base)
                || base.startsWith("https://qiujunawa.github.io/Agent-On-HTML/")) {
            base = "http://127.0.0.1:" + config.port.get() + "/ui/index-v2.html";
        }

        URI baseUri = URI.create(base);
        Map<String, String> query = parseQuery(baseUri.getRawQuery());

        query.put("mcbridge", "1");
        query.put("real_host", "1");
        query.put("side", "client");
        query.put("host_os", System.getProperty("os.name", "unknown"));
        query.put("game_version", "1.21.1");
        query.put("mod_version", McBridge.MOD_VERSION);
        query.put("layout", layout.name().toLowerCase());
        query.put("session", session);
        query.put("bridge", config.bindMode.get().host() + ":" + config.port.get());
        var pending = BridgePairing.pendingSummaries();
        if (!pending.isEmpty()) {
            query.put("pair", String.valueOf(pending.get(0).get("pairId")));
        }

        String joined = joinQuery(query);
        try {
            return new URI(
                    baseUri.getScheme(),
                    baseUri.getAuthority(),
                    baseUri.getPath(),
                    joined,
                    baseUri.getFragment()
            ).toString();
        } catch (Exception e) {
            return base;
        }
    }

    private static Map<String, String> parseQuery(String rawQuery) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawQuery == null || rawQuery.isBlank()) {
            return out;
        }
        for (String pair : rawQuery.split("&")) {
            int eq = pair.indexOf('=');
            if (eq <= 0) {
                continue;
            }
            String key = urlDecode(pair.substring(0, eq));
            String value = urlDecode(pair.substring(eq + 1));
            out.put(key, value);
        }
        return out;
    }

    private static String joinQuery(Map<String, String> query) {
        StringBuilder out = new StringBuilder();
        for (Map.Entry<String, String> entry : query.entrySet()) {
            if (out.length() > 0) {
                out.append('&');
            }
            out.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8));
            out.append('=');
            out.append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return out.toString();
    }

    private static String urlDecode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }
}
