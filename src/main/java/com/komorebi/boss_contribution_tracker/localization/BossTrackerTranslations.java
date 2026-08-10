package com.komorebi.boss_contribution_tracker.localization;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.IllegalFormatException;
import java.util.Locale;
import java.util.Map;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Resolves bundled translations on the server so clients do not need the mod.
 */
public final class BossTrackerTranslations {

    public static final String DEFAULT_LANGUAGE = "en_us";

    private static final Logger LOGGER = LoggerFactory.getLogger("BossDamageTracker");
    private static final String ZH_CN = "zh_cn";
    private static final String RESOURCE_ROOT = "/assets/boss_contribution_tracker/lang/";
    private static final Map<String, String> EN_US_TRANSLATIONS = load(DEFAULT_LANGUAGE);
    private static final Map<String, String> ZH_CN_TRANSLATIONS = load(ZH_CN);

    private BossTrackerTranslations() {
    }

    public static String getLanguage(CommandSourceStack source) {
        if (source.getEntity() instanceof ServerPlayer player) {
            return getLanguage(player);
        }
        return DEFAULT_LANGUAGE;
    }

    public static String getLanguage(ServerPlayer player) {
        return normalizeLanguage(player.clientInformation().language());
    }

    public static String translate(String language, String key, Object... arguments) {
        Map<String, String> selected = ZH_CN.equals(normalizeLanguage(language))
            ? ZH_CN_TRANSLATIONS
            : EN_US_TRANSLATIONS;
        String template = selected.getOrDefault(key, EN_US_TRANSLATIONS.getOrDefault(key, key));
        if (arguments.length == 0) {
            return template;
        }

        try {
            return String.format(Locale.ROOT, template, arguments);
        } catch (IllegalFormatException exception) {
            LOGGER.error("Invalid translation format for key {}", key, exception);
            return template;
        }
    }

    public static MutableComponent component(
        String language,
        String key,
        ChatFormatting color,
        Object... arguments
    ) {
        return Component.literal(translate(language, key, arguments)).withStyle(color);
    }

    private static String normalizeLanguage(String language) {
        if (language == null) {
            return DEFAULT_LANGUAGE;
        }
        String normalized = language.toLowerCase(Locale.ROOT);
        return ZH_CN.equals(normalized) ? ZH_CN : DEFAULT_LANGUAGE;
    }

    private static Map<String, String> load(String language) {
        String resourcePath = RESOURCE_ROOT + language + ".json";
        try (InputStream input = BossTrackerTranslations.class.getResourceAsStream(resourcePath)) {
            if (input == null) {
                LOGGER.error("Missing translation resource {}", resourcePath);
                return Map.of();
            }

            JsonObject root = JsonParser.parseReader(
                new InputStreamReader(input, StandardCharsets.UTF_8)).getAsJsonObject();
            Map<String, String> translations = new HashMap<>();
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                JsonElement value = entry.getValue();
                if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isString()) {
                    translations.put(entry.getKey(), value.getAsString());
                } else {
                    LOGGER.warn("Ignoring non-string translation value for key {}", entry.getKey());
                }
            }
            return Map.copyOf(translations);
        } catch (IOException | RuntimeException exception) {
            LOGGER.error("Failed to load translation resource {}", resourcePath, exception);
            return Map.of();
        }
    }
}
