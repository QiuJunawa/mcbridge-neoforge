package com.qiujunawa.mcbridge.http;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal JSON reader/writer for bridge request/response payloads.
 *
 * <p>Only the subset needed by this mod is supported: objects, arrays, strings,
 * numbers, booleans and null. Numbers are returned as {@link Double}; integer fields
 * callers should read through {@link #asInt(Object)}.</p>
 */
public final class Json {

    private final String source;
    private int index;

    private Json(String source) {
        this.source = source == null ? "" : source;
    }

    public static Object parse(String text) {
        Json parser = new Json(text);
        parser.skipWhitespace();
        Object value = parser.readValue();
        parser.skipWhitespace();
        if (parser.index != parser.source.length()) {
            throw new IllegalArgumentException("Unexpected trailing JSON at offset " + parser.index);
        }
        return value;
    }

    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(out, value);
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> asObject(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException("JSON body must be an object");
        }
        return (Map<String, Object>) map;
    }

    public static String asString(Object value, String fallback) {
        return value == null ? fallback : String.valueOf(value);
    }

    public static int asInt(Object value, int fallback) {
        if (value instanceof Number number) {
            return number.intValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Integer.parseInt(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static double asDouble(Object value, double fallback) {
        if (value instanceof Number number) {
            return number.doubleValue();
        }
        if (value == null) {
            return fallback;
        }
        try {
            return Double.parseDouble(String.valueOf(value));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    public static boolean asBool(Object value, boolean fallback) {
        if (value instanceof Boolean bool) {
            return bool;
        }
        if (value == null) {
            return fallback;
        }
        return Boolean.parseBoolean(String.valueOf(value));
    }

    private Object readValue() {
        skipWhitespace();
        if (index >= source.length()) {
            throw new IllegalArgumentException("Unexpected end of JSON");
        }
        char c = source.charAt(index);
        if (c == '{') {
            return readObject();
        }
        if (c == '[') {
            return readArray();
        }
        if (c == '"') {
            return readString();
        }
        if (source.startsWith("true", index)) {
            index += 4;
            return Boolean.TRUE;
        }
        if (source.startsWith("false", index)) {
            index += 5;
            return Boolean.FALSE;
        }
        if (source.startsWith("null", index)) {
            index += 4;
            return null;
        }
        int start = index;
        while (index < source.length() && "-+0123456789.eE".indexOf(source.charAt(index)) >= 0) {
            index++;
        }
        if (start == index) {
            throw new IllegalArgumentException("Unexpected JSON token at offset " + index);
        }
        return Double.parseDouble(source.substring(start, index));
    }

    private Map<String, Object> readObject() {
        Map<String, Object> result = new LinkedHashMap<>();
        index++; // '{'
        skipWhitespace();
        if (peek() == '}') {
            index++;
            return result;
        }
        while (true) {
            skipWhitespace();
            String key = readString();
            skipWhitespace();
            expect(':');
            Object value = readValue();
            result.put(key, value);
            skipWhitespace();
            char c = peek();
            if (c == ',') {
                index++;
                continue;
            }
            if (c == '}') {
                index++;
                return result;
            }
            throw new IllegalArgumentException("Expected ',' or '}' in object at offset " + index);
        }
    }

    private List<Object> readArray() {
        List<Object> result = new ArrayList<>();
        index++; // '['
        skipWhitespace();
        if (peek() == ']') {
            index++;
            return result;
        }
        while (true) {
            result.add(readValue());
            skipWhitespace();
            char c = peek();
            if (c == ',') {
                index++;
                continue;
            }
            if (c == ']') {
                index++;
                return result;
            }
            throw new IllegalArgumentException("Expected ',' or ']' in array at offset " + index);
        }
    }

    private String readString() {
        expect('"');
        StringBuilder out = new StringBuilder();
        while (index < source.length()) {
            char c = source.charAt(index++);
            if (c == '"') {
                return out.toString();
            }
            if (c == '\\' && index < source.length()) {
                char escaped = source.charAt(index++);
                switch (escaped) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'n': out.append('\n'); break;
                    case 't': out.append('\t'); break;
                    case 'r': out.append('\r'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'u':
                        if (index + 4 <= source.length()) {
                            out.append((char) Integer.parseInt(source.substring(index, index + 4), 16));
                            index += 4;
                        }
                        break;
                    default: out.append(escaped);
                }
            } else {
                out.append(c);
            }
        }
        throw new IllegalArgumentException("Unterminated JSON string");
    }

    private static void writeValue(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeString(out, String.valueOf(entry.getKey()));
                out.append(':');
                writeValue(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            boolean first = true;
            for (Object item : list) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                writeValue(out, item);
            }
            out.append(']');
        } else if (value instanceof Number number) {
            out.append(number.toString());
        } else if (value instanceof Boolean bool) {
            out.append(bool);
        } else {
            writeString(out, String.valueOf(value));
        }
    }

    private static void writeString(StringBuilder out, String value) {
        out.append('"');
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\t': out.append("\\t"); break;
                case '\r': out.append("\\r"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                default:
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
            }
        }
        out.append('"');
    }

    private void skipWhitespace() {
        while (index < source.length() && Character.isWhitespace(source.charAt(index))) {
            index++;
        }
    }

    private char peek() {
        return index >= source.length() ? '\0' : source.charAt(index);
    }

    private void expect(char expected) {
        if (peek() != expected) {
            throw new IllegalArgumentException("Expected '" + expected + "' at offset " + index);
        }
        index++;
    }
}
