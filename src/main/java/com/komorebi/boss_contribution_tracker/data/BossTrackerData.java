package com.komorebi.boss_contribution_tracker.data;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 持久化存储（JSON 格式）。历史战斗记录写入
 * <存档目录>/boss_contribution_tracker/boss_damage_history.json，服务端重启后仍保留。
 */
public class BossTrackerData {

    private static final Logger LOGGER = LoggerFactory.getLogger("BossDamageTracker");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String FILE_NAME = "boss_damage_history.json";
    private static final int MAX_RECORDS = 200;

    private final Path file;
    private final List<BossFightRecord> fights = new ArrayList<>();
    private boolean dirty = false;

    private BossTrackerData(Path file) {
        this.file = file;
        load();
    }

    public static BossTrackerData get(MinecraftServer server) {
        Path dir = server.getWorldPath(LevelResource.ROOT).resolve("boss_contribution_tracker");
        return new BossTrackerData(dir.resolve(FILE_NAME));
    }

    private void load() {
        if (!Files.exists(file)) {
            return;
        }
        try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            Wrapper w = GSON.fromJson(reader, Wrapper.class);
            if (w != null && w.fights != null) {
                fights.clear();
                fights.addAll(w.fights);
            }
        } catch (Exception e) {
            LOGGER.error("Failed to load boss damage history from {}", file, e);
        }
    }

    /** 新记录插到最前，保存最新的 N 条。 */
    public synchronized void addFight(BossFightRecord record) {
        fights.add(0, record);
        while (fights.size() > MAX_RECORDS) {
            fights.remove(fights.size() - 1);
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
                Wrapper w = new Wrapper();
                w.fights = fights;
                GSON.toJson(w, writer);
            }
            dirty = false;
        } catch (IOException e) {
            LOGGER.error("Failed to save boss damage history to {}", file, e);
        }
    }

    public static class Wrapper {
        public int version = 1;
        public List<BossFightRecord> fights = new ArrayList<>();
    }
}
