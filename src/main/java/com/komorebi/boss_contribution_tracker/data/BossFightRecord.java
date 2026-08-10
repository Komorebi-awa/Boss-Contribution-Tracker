package com.komorebi.boss_contribution_tracker.data;

import com.komorebi.boss_contribution_tracker.localization.BossTrackerTranslations;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A completed boss fight. Public fields allow direct Gson serialization.
 */
public class BossFightRecord {

    public String bossType = "";
    public String bossName = "";
    public String dimension = "";
    public long startTick;
    public long endTick;
    public String endReason = "KILLED";
    public List<PlayerDamageEntry> players = new ArrayList<>();
    public double nonPlayerDamage;

    public static class PlayerDamageEntry {
        public UUID uuid;
        public String name;
        public double damage;
        public double effectiveDamageTaken;
        public long targetTicks;
    }

    public double getTotalDamage() {
        double total = nonPlayerDamage;
        for (PlayerDamageEntry entry : players) {
            total += entry.damage;
        }
        return total;
    }

    public int getDurationSeconds() {
        return Math.max(0, (int) ((endTick - startTick) / 20L));
    }

    public PlayerDamageEntry getBestDamageEntry() {
        PlayerDamageEntry best = null;
        for (PlayerDamageEntry entry : players) {
            if (entry.damage > 0.0 && (best == null || entry.damage > best.damage)) {
                best = entry;
            }
        }
        return best;
    }

    public PlayerDamageEntry getBestEffectiveDamageTakenEntry() {
        PlayerDamageEntry best = null;
        for (PlayerDamageEntry entry : players) {
            if (entry.effectiveDamageTaken > 0.0
                && (best == null || entry.effectiveDamageTaken > best.effectiveDamageTaken)) {
                best = entry;
            }
        }
        return best;
    }

    public PlayerDamageEntry getBestTargetTimeEntry() {
        PlayerDamageEntry best = null;
        for (PlayerDamageEntry entry : players) {
            if (entry.targetTicks > 0L && (best == null || entry.targetTicks > best.targetTicks)) {
                best = entry;
            }
        }
        return best;
    }

    public String getEndReasonText() {
        return getEndReasonText(BossTrackerTranslations.DEFAULT_LANGUAGE);
    }

    public String getEndReasonText(String language) {
        return BossTrackerTranslations.translate(language, getEndReasonTranslationKey());
    }

    public String getEndReasonTranslationKey() {
        return switch (endReason) {
            case "KILLED" -> "message.boss_contribution_tracker.end_reason.killed";
            case "TARGET_LOST" -> "message.boss_contribution_tracker.end_reason.target_lost";
            case "UNLOADED" -> "message.boss_contribution_tracker.end_reason.unloaded";
            case "SHUTDOWN" -> "message.boss_contribution_tracker.end_reason.shutdown";
            default -> "message.boss_contribution_tracker.end_reason.unknown";
        };
    }

    public boolean mentionsPlayer(String name) {
        if (name == null) {
            return true;
        }
        for (PlayerDamageEntry entry : players) {
            if (entry.name != null && entry.name.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
