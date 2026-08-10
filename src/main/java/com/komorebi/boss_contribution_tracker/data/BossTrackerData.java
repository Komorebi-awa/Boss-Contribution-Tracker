package com.komorebi.boss_contribution_tracker.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Stores fight history in <world>/boss_contribution_tracker/boss_damage_history.json.
 */
public class BossTrackerData {

    private static final Logger LOGGER = LoggerFactory.getLogger("BossDamageTracker");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "boss_damage_history.json";
    private static final int MAX_RECORDS = 200;

    private final Path file;
    private final List<BossFightRecord> fights = new ArrayList<>();
    private boolean dirty;

    private BossTrackerData(Path file) {
        this.file = file;
        load();
    }

    public static BossTrackerData get(MinecraftServer server) {
        Path directory = server.getWorldPath(LevelResource.ROOT).resolve("boss_contribution_tracker");
        return new BossTrackerData(directory.resolve(FILE_NAME));
    }

    private void load() {
        if (!Files.exists(file)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Wrapper wrapper = GSON.fromJson(reader, Wrapper.class);
            if (wrapper != null && wrapper.fights != null) {
                fights.clear();
                fights.addAll(wrapper.fights);
            }
        } catch (Exception exception) {
            LOGGER.error("Failed to load boss damage history from {}", file, exception);
        }
    }

    public synchronized void addFight(BossFightRecord record) {
        fights.addFirst(record);
        while (fights.size() > MAX_RECORDS) {
            fights.removeLast();
        }
        dirty = true;
        save();
    }

    public synchronized List<BossFightRecord> getFights() {
        return Collections.unmodifiableList(new ArrayList<>(fights));
    }

    public synchronized void clear() {
        fights.clear();
        dirty = true;
        save();
    }

    public synchronized void saveIfDirty() {
        if (dirty) {
            save();
        }
    }

    public synchronized void save() {
        try {
            Files.createDirectories(file.getParent());
            try (Writer writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
                Wrapper wrapper = new Wrapper();
                wrapper.fights = fights;
                GSON.toJson(wrapper, writer);
            }
            dirty = false;
        } catch (IOException exception) {
            LOGGER.error("Failed to save boss damage history to {}", file, exception);
        }
    }

    public static class Wrapper {
        public int version = 1;
        public List<BossFightRecord> fights = new ArrayList<>();
    }
}
