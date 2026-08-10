package com.komorebi.boss_contribution_tracker.data;

import com.komorebi.boss_contribution_tracker.localization.BossTrackerTranslations;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * 一场已完成 Boss 战斗的统计结果（也是 JSON 持久化存储的一条记录）。
 * 字段全部 public 以配合 Gson 直接序列化/反序列化。
 */
public class BossFightRecord {

    /** 实体类型注册名，如 "minecraft:wither"。 */
    public String bossType = "";
    /** Boss 显示名，如 "Wither"。 */
    public String bossName = "";
    /** Boss 所在维度，如 "minecraft:the_end"。 */
    public String dimension = "";
    /** 统计开始 tick（玩家首次对 Boss 造成伤害时）。 */
    public long startTick;
    /** 统计结束 tick。 */
    public long endTick;
    /** 结束原因：KILLED / TARGET_LOST / UNLOADED / SHUTDOWN。 */
    public String endReason = "KILLED";
    /** 各玩家造成的伤害（按伤害量从大到小排列）。 */
    public List<PlayerDamageEntry> players = new ArrayList<>();
    /** 无源伤害（非玩家造成的伤害，如掉落/火烧/窒息等），单独统计并累加进总伤害。 */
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
        for (PlayerDamageEntry e : players) {
            total += e.damage;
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
        for (PlayerDamageEntry e : players) {
            if (e.name != null && e.name.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
