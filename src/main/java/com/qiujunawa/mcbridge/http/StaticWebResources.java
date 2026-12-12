package com.qiujunawa.mcbridge.http;

import com.sun.net.httpserver.HttpExchange;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.Optional;

/**
 * Serves the AOH v2 UI and bundled mcbridge plugin from the mod jar.
 *
 * <p>These resources are intentionally exposed without bearer authentication. They are static
 * embedded files, while every game/host action still goes through the authenticated JSON endpoints.
 */
public final class StaticWebResources {

    private static final Map<String, String> MIME = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("js", "application/javascript; charset=utf-8"),
            Map.entry("mjs", "application/javascript; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("json", "application/json; charset=utf-8"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("woff", "font/woff"),
            Map.entry("woff2", "font/woff2"),
            Map.entry("ttf", "font/ttf"),
            Map.entry("otf", "font/otf"),
            Map.entry("map", "application/json; charset=utf-8"),
            Map.entry("txt", "text/plain; charset=utf-8")
    );

    private static final String WEB_ROOT = "/mcbridge-web/";
    private static final String PLUGIN_ROOT = "/mcbridge-plugins/";
    private static final int MAX_BYTES = 8 * 1024 * 1024;

    private StaticWebResources() {
    }

    /** @return true when the request was handled, false when it is not a known static route. */
    public static boolean serve(HttpExchange exchange, String path) throws IOException {
        if (!"GET".equals(exchange.getRequestMethod()) || path == null) {
            return false;
        }

        String root;
        String relative;
        if ("/ui".equals(path) || "/ui/".equals(path)) {
            root = WEB_ROOT;
            relative = "index-v2.html";
        } else if (path.startsWith("/ui/")) {
            root = WEB_ROOT;
            relative = path.substring("/ui/".length());
        } else if (path.startsWith("/plugin-lib/")) {
            root = PLUGIN_ROOT;
            relative = path.substring("/plugin-lib/".length());
        } else {
            return false;
        }

        Optional<byte[]> resource = readResource(root, relative);
        if (resource.isEmpty()) {
            exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
            exchange.sendResponseHeaders(404, -1);
            return true;
        }

        byte[] bytes = resource.get();
        exchange.getResponseHeaders().set("Content-Type", contentType(relative));
        exchange.getResponseHeaders().set("Cache-Control", "no-store");
        exchange.sendResponseHeaders(200, bytes.length);
        try (OutputStream out = exchange.getResponseBody()) {
            out.write(bytes);
        }
        return true;
    }

    private static Optional<byte[]> readResource(String root, String relative) throws IOException {
        String normalized = normalize(relative);
        if (normalized == null) {
            return Optional.empty();
        }
        String location = root + normalized;
        try (InputStream in = StaticWebResources.class.getResourceAsStream(location)) {
            if (in == null) {
                return Optional.empty();
            }
            byte[] bytes = in.readNBytes(MAX_BYTES + 1);
            if (bytes.length > MAX_BYTES) {
                throw new IOException("Embedded resource is too large: " + location);
            }
            return Optional.of(bytes);
        }
    }

    private static String normalize(String relative) {
        String decoded;
        try {
            decoded = URLDecoder.decode(relative == null ? "" : relative, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return null;
        }
        String normalized = decoded.replace('\\', '/');
        if (normalized.isEmpty() || normalized.contains("..")) {
            return null;
        }
        String[] parts = normalized.split("/");
        StringBuilder out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty() || ".".equals(part)) {
                continue;
            }
            if (part.contains(":")) {
                return null;
            }
            if (out.length() > 0) {
                out.append('/');
            }
            out.append(part);
        }
        return out.length() == 0 ? null : out.toString();
    }

    private static String contentType(String relative) {
        int dot = relative.lastIndexOf('.');
        if (dot < 0 || dot == relative.length() - 1) {
            return "application/octet-stream";
        }
        String extension = relative.substring(dot + 1).toLowerCase();
        return MIME.getOrDefault(extension, "application/octet-stream");
    }
}
