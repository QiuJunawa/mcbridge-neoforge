package com.qiujunawa.mcbridge.chat;

import com.qiujunawa.mcbridge.config.BridgeConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;
import net.minecraft.util.FormattedCharSequence;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.ToastAddEvent;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Captures client-local UI text that does not arrive through the normal chat network channel.
 *
 * <p>These values are kept as a dedicated UI snapshot and are not mixed into the chat history.
 * Actionbar/title/subtitle are polled from the client GUI; local chat additions are detected
 * from the chat component; toasts are captured through the NeoForge add event. Each category
 * has its own configuration switch.</p>
 */
@EventBusSubscriber(modid = "mcbridge", value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class ClientUiCapture {

    private static final int MAX_TOASTS = 10;
    private static final int MAX_LOCAL_CHAT = 50;

    private static final Field OVERLAY_FIELD = field(Gui.class, "overlayMessageString");
    private static final Field TITLE_FIELD = field(Gui.class, "title");
    private static final Field SUBTITLE_FIELD = field(Gui.class, "subtitle");
    private static final Field CHAT_MESSAGES_FIELD = field(ChatComponent.class, "allMessages");
    private static final Field TOAST_TITLE_FIELD = field(SystemToast.class, "title");
    private static final Field TOAST_LINES_FIELD = field(SystemToast.class, "messageLines");

    private static volatile String actionbar = "";
    private static volatile String title = "";
    private static volatile String subtitle = "";
    private static volatile List<Map<String, Object>> toasts = List.of();
    private static volatile List<Map<String, Object>> localChat = List.of();

    private static String lastActionbar = "";
    private static String lastTitle = "";
    private static String lastSubtitle = "";
    private static boolean chatSeeded = false;
    private static boolean markNetworkNext = false;
    private static final Set<String> recordedKeys = ConcurrentHashMap.newKeySet();

    private ClientUiCapture() {
    }

    /** Called after the normal network chat event records a message, so the poller can mark that GUI entry as seen. */
    public static void markNetworkRecorded() {
        markNetworkNext = true;
    }

    /** Dedicated UI snapshot exposed by the bridge API. */
    public static Map<String, Object> snapshot() {
        BridgeConfig config = BridgeConfig.CONFIG;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("available", true);
        out.put("actionbar", actionbar);
        out.put("title", title);
        out.put("subtitle", subtitle);
        out.put("toasts", toasts);
        out.put("localChat", localChat);
        Map<String, Object> switches = new LinkedHashMap<>();
        switches.put("captureActionbar", config.captureActionbar.get());
        switches.put("captureTitles", config.captureTitles.get());
        switches.put("captureToasts", config.captureToasts.get());
        switches.put("captureLocalChat", config.captureLocalChat.get());
        out.put("switches", switches);
        return out;
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.gui == null || !BridgeConfig.CONFIG.chatEnabled.get()) {
            return;
        }
        if (BridgeConfig.CONFIG.captureActionbar.get()) {
            pollActionbar(mc.gui);
        }
        if (BridgeConfig.CONFIG.captureTitles.get()) {
            pollTitles(mc.gui);
        }
        if (BridgeConfig.CONFIG.captureLocalChat.get()) {
            pollLocalChat(mc);
        }
    }

    @SubscribeEvent
    public static void onToast(ToastAddEvent event) {
        BridgeConfig config = BridgeConfig.CONFIG;
        if (!config.chatEnabled.get() || !config.captureToasts.get()) {
            return;
        }
        Object toast = event.getToast();
        String titleText = "";
        List<?> lines = List.of();
        if (toast instanceof SystemToast systemToast) {
            Component titleComponent = get(systemToast, TOAST_TITLE_FIELD, Component.class);
            titleText = titleComponent == null ? "" : titleComponent.getString();
            lines = get(systemToast, TOAST_LINES_FIELD, List.class);
        }

        StringBuilder message = new StringBuilder(titleText);
        for (Object line : lines) {
            if (line instanceof FormattedCharSequence sequence) {
                appendLine(message, sequenceText(sequence));
            }
        }
        if (message.toString().isBlank()) {
            message.append(toast == null ? "Toast" : toast.getClass().getSimpleName());
        }

        Map<String, Object> record = new LinkedHashMap<>();
        record.put("time", System.currentTimeMillis());
        record.put("title", titleText);
        record.put("message", message.toString());
        record.put("source", toast == null ? "Toast" : toast.getClass().getSimpleName());
        addToast(record);
    }

    private static void pollActionbar(Gui gui) {
        Component overlay = get(gui, OVERLAY_FIELD, Component.class);
        String text = overlay == null ? "" : overlay.getString();
        if (text.isBlank()) {
            actionbar = "";
            lastActionbar = "";
            return;
        }
        if (!text.equals(lastActionbar)) {
            actionbar = text;
            lastActionbar = text;
        }
    }

    private static void pollTitles(Gui gui) {
        Component titleComponent = get(gui, TITLE_FIELD, Component.class);
        String titleText = titleComponent == null ? "" : titleComponent.getString();
        if (titleText.isBlank()) {
            title = "";
            lastTitle = "";
        } else if (!titleText.equals(lastTitle)) {
            title = titleText;
            lastTitle = titleText;
        }

        Component subtitleComponent = get(gui, SUBTITLE_FIELD, Component.class);
        String subtitleText = subtitleComponent == null ? "" : subtitleComponent.getString();
        if (subtitleText.isBlank()) {
            subtitle = "";
            lastSubtitle = "";
        } else if (!subtitleText.equals(lastSubtitle)) {
            subtitle = subtitleText;
            lastSubtitle = subtitleText;
        }
    }

    private static void pollLocalChat(Minecraft mc) {
        ChatComponent chat = mc.gui.getChat();
        List<?> messages = get(chat, CHAT_MESSAGES_FIELD, List.class);
        if (messages == null) {
            return;
        }

        if (!chatSeeded) {
            for (Object message : messages) {
                recordedKeys.add(chatKey(message));
            }
            chatSeeded = true;
            return;
        }

        if (markNetworkNext && !messages.isEmpty()) {
            recordedKeys.add(chatKey(messages.get(messages.size() - 1)));
            markNetworkNext = false;
        }

        for (Object message : messages) {
            String key = chatKey(message);
            if (recordedKeys.contains(key)) {
                continue;
            }
            recordedKeys.add(key);
            Component content = invoke(message, "content", Component.class);
            String text = content == null ? "" : content.getString();
            if (!text.isBlank()) {
                Map<String, Object> record = new LinkedHashMap<>();
                record.put("time", System.currentTimeMillis());
                record.put("message", text);
                addLocalChat(record);
            }
        }
    }

    private static void addToast(Map<String, Object> record) {
        synchronized (ClientUiCapture.class) {
            List<Map<String, Object>> updated = new ArrayList<>(toasts);
            updated.add(record);
            while (updated.size() > MAX_TOASTS) {
                updated.remove(0);
            }
            toasts = Collections.unmodifiableList(updated);
        }
    }

    private static void addLocalChat(Map<String, Object> record) {
        synchronized (ClientUiCapture.class) {
            List<Map<String, Object>> updated = new ArrayList<>(localChat);
            updated.add(record);
            while (updated.size() > MAX_LOCAL_CHAT) {
                updated.remove(0);
            }
            localChat = Collections.unmodifiableList(updated);
        }
    }

    private static String chatKey(Object message) {
        MessageSignature signature = invoke(message, "signature", MessageSignature.class);
        if (signature != null) {
            return "sig:" + signature;
        }
        Component content = invoke(message, "content", Component.class);
        int addedTime = invokeInt(message, "addedTime");
        return "local:" + addedTime + ":" + (content == null ? "" : content.getString());
    }

    private static Field field(Class<?> type, String name) {
        try {
            Field field = type.getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (NoSuchFieldException e) {
            return null;
        }
    }

    private static <T> T get(Object obj, Field field, Class<T> type) {
        if (obj == null || field == null) {
            return null;
        }
        try {
            Object value = field.get(obj);
            return type.isInstance(value) ? type.cast(value) : null;
        } catch (IllegalAccessException e) {
            return null;
        }
    }

    private static <T> T invoke(Object obj, String methodName, Class<T> type) {
        if (obj == null) {
            return null;
        }
        try {
            Method method = obj.getClass().getMethod(methodName);
            Object value = method.invoke(obj);
            return type.isInstance(value) ? type.cast(value) : null;
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static int invokeInt(Object obj, String methodName) {
        if (obj == null) {
            return 0;
        }
        try {
            Method method = obj.getClass().getMethod(methodName);
            Object value = method.invoke(obj);
            return value instanceof Number number ? number.intValue() : 0;
        } catch (ReflectiveOperationException e) {
            return 0;
        }
    }

    private static String sequenceText(FormattedCharSequence sequence) {
        StringBuilder builder = new StringBuilder();
        sequence.accept((index, style, codePoint) -> {
            builder.appendCodePoint(codePoint);
            return true;
        });
        return builder.toString();
    }

    private static void appendLine(StringBuilder builder, String line) {
        if (line.isBlank()) {
            return;
        }
        if (!builder.isEmpty()) {
            builder.append('\n');
        }
        builder.append(line);
    }
}
