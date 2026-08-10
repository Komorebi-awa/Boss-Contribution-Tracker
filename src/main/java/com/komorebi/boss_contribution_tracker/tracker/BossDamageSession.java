package com.komorebi.boss_contribution_tracker.tracker;

import com.komorebi.boss_contribution_tracker.data.BossFightRecord;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 一场进行中的 Boss 战斗统计。
 * 统计周期：玩家首次对 Boss 造成伤害时创建，到 Boss 被击杀 / 丢失仇恨超时 / 离开加载区域 时结束。
 * 期间 Boss 受到的"无源伤害"（非玩家来源）单独累加，最终与玩家伤害一起输出。
 */
public class BossDamageSession {

    private final UUID bossId;
    private final ResourceLocation bossType;
    private final String bossName;
    private final ResourceKey<Level> dimension;
    private final long startTick;

    private final Map<UUID, Double> playerDamage = new LinkedHashMap<>();
    private final Map<UUID, Double> effectiveDamageTaken = new HashMap<>();
    private final Map<UUID, Long> targetTicks = new HashMap<>();
    private final Map<UUID, String> playerNames = new HashMap<>();

    private double nonPlayerDamage;
    private int lostTicks;
    private boolean ended;

    public BossDamageSession(LivingEntity boss, ServerLevel level, long startTick) {
        this.bossId = boss.getUUID();
        ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(boss.getType());
        this.bossType = key != null ? key : new ResourceLocation("minecraft", "unknown");
        this.bossName = boss.getDisplayName().getString();
        this.dimension = level.dimension();
        this.startTick = startTick;
    }

    public UUID getBossId() {
        return bossId;
    }

    public ResourceLocation getBossType() {
        return bossType;
    }

    public String getBossName() {
        return bossName;
    }

    public ResourceKey<Level> getDimension() {
        return dimension;
    }

    public long getStartTick() {
        return startTick;
    }

    public double getNonPlayerDamage() {
        return nonPlayerDamage;
    }

    public boolean isEnded() {
        return ended;
    }

    public void setEnded(boolean ended) {
        this.ended = ended;
    }

    public void recordPlayerDamage(Player player, float amount) {
        UUID id = player.getUUID();
        playerDamage.merge(id, (double) amount, Double::sum);
        rememberPlayer(player);
    }

    public void recordEffectiveDamageTaken(Player player, float amount) {
        UUID id = player.getUUID();
        effectiveDamageTaken.merge(id, (double) amount, Double::sum);
        rememberPlayer(player);
    }

    public void recordTargetTick(Player player) {
        UUID id = player.getUUID();
        targetTicks.merge(id, 1L, Long::sum);
        rememberPlayer(player);
    }

    public void recordNonPlayerDamage(float amount) {
        nonPlayerDamage += amount;
    }

    /** 玩家造成伤害或 Boss 持有仇恨时调用，重置"丢失仇恨"倒计时。 */
    public void markEngaged() {
        lostTicks = 0;
    }

    /** 每 tick 调用，返回已连续丢失仇恨的 tick 数。 */
    public int incrementLostTicks() {
        return ++lostTicks;
    }

    public Map<UUID, Double> getPlayerDamageSnapshot() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(playerDamage));
    }

    public boolean hasPlayer(String name) {
        for (String n : playerNames.values()) {
            if (n != null && n.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }

    public boolean hasPlayer(UUID playerId) {
        return playerNames.containsKey(playerId);
    }

    /** 当前伤害排名（按伤害量降序），每项含玩家 UUID / 名字 / 伤害。 */
    public List<BossFightRecord.PlayerDamageEntry> getLiveEntries() {
        List<UUID> sorted = new ArrayList<>(playerNames.keySet());
        sorted.sort(Comparator
            .comparingDouble((UUID playerId) -> playerDamage.getOrDefault(playerId, 0.0))
            .reversed()
            .thenComparing(
                playerId -> playerNames.getOrDefault(playerId, playerId.toString()),
                String.CASE_INSENSITIVE_ORDER));

        List<BossFightRecord.PlayerDamageEntry> out = new ArrayList<>();
        for (UUID playerId : sorted) {
            BossFightRecord.PlayerDamageEntry p = new BossFightRecord.PlayerDamageEntry();
            p.uuid = playerId;
            p.name = playerNames.getOrDefault(playerId, playerId.toString());
            p.damage = playerDamage.getOrDefault(playerId, 0.0);
            p.effectiveDamageTaken = effectiveDamageTaken.getOrDefault(playerId, 0.0);
            p.targetTicks = targetTicks.getOrDefault(playerId, 0L);
            out.add(p);
        }
        return out;
    }

    private void rememberPlayer(Player player) {
        playerNames.put(player.getUUID(), player.getGameProfile().getName());
    }

    public BossFightRecord toRecord(String endReason, long endTick) {
        BossFightRecord r = new BossFightRecord();
        r.bossType = bossType.toString();
        r.bossName = bossName;
        r.dimension = dimension.location().toString();
        r.startTick = startTick;
        r.endTick = endTick;
        r.endReason = endReason;
        r.nonPlayerDamage = nonPlayerDamage;
        r.players = getLiveEntries();
        return r;
    }
}
