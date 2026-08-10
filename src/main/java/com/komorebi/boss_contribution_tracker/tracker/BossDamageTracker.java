package com.komorebi.boss_contribution_tracker.tracker;

import com.komorebi.boss_contribution_tracker.config.BossTrackerConfig;
import com.komorebi.boss_contribution_tracker.data.BossFightRecord;
import com.komorebi.boss_contribution_tracker.data.BossTrackerData;
import com.komorebi.boss_contribution_tracker.event.BossFightEndEvent;
import com.komorebi.boss_contribution_tracker.localization.BossTrackerTranslations;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Boss 伤害统计核心。
 *
 * 规则（对应需求 notes）：
 *  - 统计周期从玩家首次对 Boss 造成伤害开始，至 Boss 被击杀结束；
 *  - 若 Boss 丢失仇恨超过配置秒数（默认 5 秒），统计强制结束并输出结果；
 *  - Boss 受到的无源伤害（非玩家来源）单独统计，并累加进最终输出。
 *
 * 依赖的默认 Boss 标签：
 *  - forge:bosses （Forge 自带：endrer_dragon / wither）
 *  - c:bosses    （本模组附带：endrer_dragon / wither / warden / elder_guardian）
 */
public final class BossDamageTracker {

    private static final Logger LOGGER = LoggerFactory.getLogger("BossDamageTracker");

    private static final TagKey<EntityType<?>> FORGE_BOSSES =
        TagKey.create(Registries.ENTITY_TYPE, new ResourceLocation("forge", "bosses"));
    private static final TagKey<EntityType<?>> COMMON_BOSSES =
        TagKey.create(Registries.ENTITY_TYPE, new ResourceLocation("c", "bosses"));

    private static final Map<UUID, BossDamageSession> ACTIVE = new HashMap<>();
    private static final List<Consumer<BossFightRecord>> END_LISTENERS = new ArrayList<>();

    private static MinecraftServer server;
    private static BossTrackerData data;
    private static int tickCount;

    private BossDamageTracker() {
    }

    // ================= 生命周期 =================

    public static void onServerStarted(MinecraftServer srv) {
        server = srv;
        tickCount = 0;
        ACTIVE.clear();
        BossDamageDisplay.reset();
        data = BossTrackerData.get(srv);
        LOGGER.info("[BossDamageTracker] initialized, history entries: {}", data.getFights().size());
    }

    /** 服务器停止前：结束所有进行中的战斗并写盘。 */
    public static void onServerStopping() {
        if (server != null) {
            BossDamageDisplay.clearAll(server);
        }
        if (!ACTIVE.isEmpty()) {
            List<BossDamageSession> all = new ArrayList<>(ACTIVE.values());
            for (BossDamageSession s : all) {
                endSession(s, "SHUTDOWN");
            }
        }
        if (data != null) {
            data.save();
        }
    }

    public static void onServerStopped() {
        ACTIVE.clear();
        BossDamageDisplay.reset();
        data = null;
        server = null;
    }

    // ================= 事件入口 =================

    /** Records final post-mitigation damage dealt to bosses and tracked players. */
    public static void onLivingDamage(LivingDamageEvent event) {
        if (server == null || !BossTrackerConfig.COMMON.enableTracking.get()) {
            return;
        }

        float amount = event.getAmount();
        if (amount <= 0.0F) {
            return;
        }
        recordEffectiveDamageTaken(event, amount);

        LivingEntity boss = event.getEntity();
        if (boss.level().isClientSide() || !isBossType(boss.getType())) {
            return;
        }

        Player attacker = resolvePlayerAttacker(event.getSource());
        BossDamageSession session = ACTIVE.get(boss.getUUID());
        if (attacker != null) {
            if (session == null) {
                // 玩家首次对 Boss 造成伤害 —— 统计周期开始。
                session = new BossDamageSession(boss, (ServerLevel) boss.level(), server.getTickCount());
                ACTIVE.put(boss.getUUID(), session);
            }
            session.recordPlayerDamage(attacker, amount);
        } else if (session != null) {
            // 统计周期内 Boss 受到的无源（非玩家）伤害，单独累加。
            session.recordNonPlayerDamage(amount);
        }
        if (session != null) {
            // 战斗中的 Boss 无论受到什么来源的伤害都视为"仍在战斗中"。
            // 末影龙等 Boss 的攻击目标存放在自己的 phase 系统里（从不调用 Mob.setTarget()，
            // 见 vanilla EnderDragon/phases），导致 mob.getTarget() 恒为 null；
            // 若只在玩家命中时重置丢失仇恨计时，龙战间隙超过 5 秒无命中就会被误判为
            // "丢失仇恨"而提前结束统计，一场完整屠龙会被拆成多段。
            session.markEngaged();
            BossDamageDisplay.refreshSession(server, session);
        }
    }

    /** LivingDeathEvent —— Boss 被击杀，统计周期结束。 */
    public static void onLivingDeath(LivingDeathEvent event) {
        if (server == null) {
            return;
        }
        Entity e = event.getEntity();
        if (e == null || e.level().isClientSide()) {
            return;
        }
        BossDamageSession session = ACTIVE.remove(e.getUUID());
        if (session != null) {
            endSession(session, "KILLED");
        }
    }

    /** ServerTickEvent(END) —— 检测 Boss 丢失仇恨超时 / 实体消失，并周期性落盘。 */
    public static void onServerTick(MinecraftServer srv) {
        if (srv != server || srv.isRunning() == false) {
            return;
        }
        tickCount++;

        if (!ACTIVE.isEmpty()) {
            int timeoutTicks = BossTrackerConfig.COMMON.lostTargetTimeoutSeconds.get() * 20;
            List<BossDamageSession> toEnd = new ArrayList<>();
            for (BossDamageSession s : ACTIVE.values()) {
                if (s.isEnded()) {
                    continue;
                }
                ServerLevel level = srv.getLevel(s.getDimension());
                if (level == null) {
                    toEnd.add(s);
                    continue;
                }
                Entity boss = level.getEntity(s.getBossId());
                if (boss == null) {
                    toEnd.add(s);
                    continue;
                }
                if (!boss.isAlive()) {
                    toEnd.add(s);
                    continue;
                }
                LivingEntity target = boss instanceof Mob mob ? mob.getTarget() : null;
                if (target != null) {
                    s.markEngaged();
                    if (target instanceof Player player) {
                        s.recordTargetTick(player);
                    }
                } else if (s.incrementLostTicks() >= timeoutTicks) {
                    // Boss 丢失仇恨超过阈值，统计强制结束。
                    toEnd.add(s);
                }
            }
            for (BossDamageSession s : toEnd) {
                endSession(s, resolveTickEndReason(srv, s));
            }
        }

        // 每 60 秒落盘一次，防止意外崩溃丢数据。
        if (tickCount % 1200 == 0 && data != null) {
            data.saveIfDirty();
        }
        BossDamageDisplay.onServerTick(srv, tickCount);
    }

    private static String resolveTickEndReason(MinecraftServer srv, BossDamageSession s) {
        ServerLevel level = srv.getLevel(s.getDimension());
        if (level == null) {
            return "UNLOADED";
        }
        Entity boss = level.getEntity(s.getBossId());
        if (boss == null) {
            return "UNLOADED";
        }
        return boss.isAlive() ? "TARGET_LOST" : "KILLED";
    }

    // ================= 结束战斗 =================

    private static void endSession(BossDamageSession session, String reason) {
        if (session.isEnded()) {
            return;
        }
        session.setEnded(true);
        ACTIVE.remove(session.getBossId());
        if (server != null) {
            BossDamageDisplay.refreshAll(server);
        }

        long endTick = server != null ? server.getTickCount() : session.getStartTick();
        BossFightRecord record = session.toRecord(reason, endTick);

        if (data != null) {
            data.addFight(record);
        }
        // 自定义 Forge 事件：供其他模组监听。
        MinecraftForge.EVENT_BUS.post(new BossFightEndEvent(record));
        for (Consumer<BossFightRecord> listener : List.copyOf(END_LISTENERS)) {
            try {
                listener.accept(record);
            } catch (Exception ex) {
                LOGGER.error("Boss fight end listener failed", ex);
            }
        }
        // 输出结果。
        LOGGER.info("[BossDamageTracker] fight ended:\n{}", renderRecord(record));
        if (server != null) {
            Set<UUID> notifiedPlayers = new HashSet<>();
            for (BossFightRecord.PlayerDamageEntry entry : record.players) {
                if (entry.uuid == null || !notifiedPlayers.add(entry.uuid)) {
                    continue;
                }
                ServerPlayer player = server.getPlayerList().getPlayer(entry.uuid);
                if (player == null) {
                    continue;
                }
                try {
                    String language = BossTrackerTranslations.getLanguage(player);
                    player.sendSystemMessage(renderFightSummary(record, language), false);
                } catch (Exception exception) {
                    LOGGER.warn(
                        "Failed to send fight result to {}",
                        player.getGameProfile().getName(),
                        exception);
                }
            }
        }
    }

    // ================= Boss 判定 =================

    public static boolean isBoss(Entity entity) {
        if (entity == null || entity.level().isClientSide()) {
            return false;
        }
        return isBossType(entity.getType());
    }

    public static boolean isBossType(EntityType<?> type) {
        ResourceLocation key = BuiltInRegistries.ENTITY_TYPE.getKey(type);
        if (key == null) {
            return false;
        }
        String id = key.toString();

        List<? extends String> blacklist = BossTrackerConfig.COMMON.bossBlacklist.get();
        if (blacklist.contains(id)) {
            return false;
        }

        List<? extends String> whitelist = BossTrackerConfig.COMMON.bossWhitelist.get();
        boolean matchesWhitelist = !whitelist.isEmpty() && whitelist.contains(id);
        boolean matchesTag = type.is(FORGE_BOSSES) || type.is(COMMON_BOSSES);
        return matchesWhitelist || matchesTag;
    }

    /** 解析造成伤害的玩家：近战玩家、玩家发射的弹射物（箭/雪球/鱼竿/火球等）。 */
    private static Player resolvePlayerAttacker(DamageSource source) {
        if (source == null) {
            return null;
        }
        Entity sourceEntity = source.getEntity();
        Entity directEntity = source.getDirectEntity();
        if (sourceEntity instanceof Player p) {
            return p;
        }
        if (directEntity instanceof Player p) {
            return p;
        }
        if (directEntity instanceof Projectile proj && proj.getOwner() instanceof Player p) {
            return p;
        }
        if (sourceEntity instanceof Projectile proj && proj.getOwner() instanceof Player p) {
            return p;
        }
        return null;
    }

    private static void recordEffectiveDamageTaken(LivingDamageEvent event, float amount) {
        if (!(event.getEntity() instanceof ServerPlayer player)) {
            return;
        }

        Mob boss = resolveBossAttacker(event.getSource());
        if (boss == null || boss.getTarget() != player) {
            return;
        }

        BossDamageSession session = ACTIVE.get(boss.getUUID());
        if (session != null) {
            session.recordEffectiveDamageTaken(player, amount);
        }
    }

    private static Mob resolveBossAttacker(DamageSource source) {
        if (source == null) {
            return null;
        }

        Mob attacker = resolveMob(source.getEntity());
        return attacker != null ? attacker : resolveMob(source.getDirectEntity());
    }

    private static Mob resolveMob(Entity entity) {
        if (entity instanceof Mob mob) {
            return mob;
        }
        if (entity instanceof Projectile projectile && projectile.getOwner() instanceof Mob mob) {
            return mob;
        }
        return null;
    }

    // ================= 面向其他模组的 API =================

    /** 查询某个 Boss 是否有正在进行的统计。 */
    public static boolean isFightActive(UUID bossId) {
        return ACTIVE.containsKey(bossId);
    }

    public static BossDamageSession getActiveSession(UUID bossId) {
        return ACTIVE.get(bossId);
    }

    public static List<BossDamageSession> getActiveSessions() {
        return Collections.unmodifiableList(new ArrayList<>(ACTIVE.values()));
    }

    /** 当前进行中战斗里，各玩家对指定 Boss 的伤害快照（UUID -> 伤害）。 */
    public static Map<UUID, Double> getActivePlayerDamage(UUID bossId) {
        BossDamageSession s = ACTIVE.get(bossId);
        return s != null ? s.getPlayerDamageSnapshot() : Collections.emptyMap();
    }

    /** 当前进行中战斗里，指定 Boss 受到的无源伤害。 */
    public static double getActiveNonPlayerDamage(UUID bossId) {
        BossDamageSession s = ACTIVE.get(bossId);
        return s != null ? s.getNonPlayerDamage() : 0.0;
    }

    /** 历史战斗记录（持久化 JSON 中的数据）。 */
    public static List<BossFightRecord> getFightHistory(MinecraftServer srv) {
        if (srv == null) {
            return Collections.emptyList();
        }
        BossTrackerData d = (srv == server) ? data : BossTrackerData.get(srv);
        return d != null ? d.getFights() : Collections.emptyList();
    }

    /** 清空历史记录。 */
    public static void clearHistory(MinecraftServer srv) {
        BossTrackerData d = (srv == server) ? data : BossTrackerData.get(srv);
        if (d != null) {
            d.clear();
        }
    }

    /** 注册一个"战斗结束"监听器（与 BossFightEndEvent 等价，用 lambda 即可）。 */
    public static void addFightEndListener(Consumer<BossFightRecord> listener) {
        END_LISTENERS.add(listener);
    }

    // ================= 输出格式化 =================

    public static String formatDamage(double damage) {
        return String.format(Locale.ROOT, "%.1f", damage);
    }

    public static String formatDuration(int seconds) {
        return formatDuration(seconds, BossTrackerTranslations.DEFAULT_LANGUAGE);
    }

    public static String formatDuration(int seconds, String language) {
        if (seconds < 60) {
            return BossTrackerTranslations.translate(
                language, "message.boss_contribution_tracker.duration.seconds", seconds);
        }
        return BossTrackerTranslations.translate(
            language,
            "message.boss_contribution_tracker.duration.minutes_seconds",
            seconds / 60,
            seconds % 60);
    }

    public static String formatTargetDuration(long targetTicks, String language) {
        long safeTicks = Math.max(0L, targetTicks);
        if (safeTicks < 1200L) {
            return BossTrackerTranslations.translate(
                language,
                "message.boss_contribution_tracker.duration.seconds",
                formatDamage(safeTicks / 20.0));
        }
        return BossTrackerTranslations.translate(
            language,
            "message.boss_contribution_tracker.duration.minutes_seconds",
            safeTicks / 1200L,
            formatDamage((safeTicks % 1200L) / 20.0));
    }

    public static Component renderFightSummary(BossFightRecord record, String language) {
        MutableComponent output = BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.summary.title",
            ChatFormatting.GOLD,
            record.bossName);
        output.append("\n").append(Component.literal(
            renderBestEffectiveDamageTaken(record, language)).withStyle(ChatFormatting.GREEN));
        output.append("\n").append(Component.literal(
            renderBestDamage(record, language)).withStyle(ChatFormatting.RED));
        output.append("\n").append(Component.literal(
            renderBestTargetTime(record, language)).withStyle(ChatFormatting.AQUA));

        MutableComponent details = BossTrackerTranslations.component(
                language,
                "message.boss_contribution_tracker.summary.details",
                ChatFormatting.GREEN)
            .withStyle(style -> style.withClickEvent(new ClickEvent(
                ClickEvent.Action.SUGGEST_COMMAND, "/bosstrack history 1")));
        output.append("\n").append(details);
        return output;
    }

    private static String renderBestEffectiveDamageTaken(
        BossFightRecord record,
        String language
    ) {
        BossFightRecord.PlayerDamageEntry entry = record.getBestEffectiveDamageTakenEntry();
        if (entry == null) {
            return BossTrackerTranslations.translate(
                language, "message.boss_contribution_tracker.summary.best_tank.none");
        }
        return BossTrackerTranslations.translate(
            language,
            "message.boss_contribution_tracker.summary.best_tank",
            entry.name,
            formatDamage(entry.effectiveDamageTaken));
    }

    private static String renderBestDamage(BossFightRecord record, String language) {
        BossFightRecord.PlayerDamageEntry entry = record.getBestDamageEntry();
        if (entry == null) {
            return BossTrackerTranslations.translate(
                language, "message.boss_contribution_tracker.summary.best_damage.none");
        }
        return BossTrackerTranslations.translate(
            language,
            "message.boss_contribution_tracker.summary.best_damage",
            entry.name,
            formatDamage(entry.damage));
    }

    private static String renderBestTargetTime(BossFightRecord record, String language) {
        BossFightRecord.PlayerDamageEntry entry = record.getBestTargetTimeEntry();
        if (entry == null) {
            return BossTrackerTranslations.translate(
                language, "message.boss_contribution_tracker.summary.best_target.none");
        }
        return BossTrackerTranslations.translate(
            language,
            "message.boss_contribution_tracker.summary.best_target",
            entry.name,
            formatTargetDuration(entry.targetTicks, language));
    }

    public static String renderRecord(BossFightRecord record) {
        return renderRecord(record, BossTrackerTranslations.DEFAULT_LANGUAGE);
    }

    public static String renderRecord(BossFightRecord record, String language) {
        return renderRecordComponent(record, language).getString();
    }

    public static MutableComponent renderRecordComponent(
        BossFightRecord record,
        String language
    ) {
        MutableComponent output = Component.empty();
        output.append(BossTrackerTranslations.component(
            language, "message.boss_contribution_tracker.report.title", ChatFormatting.GOLD)).append("\n");
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.boss",
            ChatFormatting.GOLD,
            record.bossName,
            record.bossType)).append("\n");
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.result",
            ChatFormatting.YELLOW,
            record.getEndReasonText(language))).append("\n");
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.duration",
            ChatFormatting.AQUA,
            formatDuration(record.getDurationSeconds(), language))).append("\n");
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.ranking",
            ChatFormatting.GREEN)).append("\n");

        List<BossFightRecord.PlayerDamageEntry> sorted = new ArrayList<>(record.players);
        sorted.sort(Comparator.comparingDouble(
            (BossFightRecord.PlayerDamageEntry entry) -> entry.damage).reversed());
        if (sorted.isEmpty()) {
            output.append(BossTrackerTranslations.component(
                language,
                "message.boss_contribution_tracker.report.no_player_damage",
                ChatFormatting.GRAY)).append("\n");
        } else {
            int rank = 1;
            for (BossFightRecord.PlayerDamageEntry entry : sorted) {
                output.append(BossTrackerTranslations.component(
                    language,
                    "message.boss_contribution_tracker.report.player_damage",
                    ChatFormatting.AQUA,
                    rank++,
                    entry.name,
                    formatDamage(entry.damage),
                    formatDamage(entry.effectiveDamageTaken),
                    formatTargetDuration(entry.targetTicks, language))).append("\n");
            }
        }
        if (record.nonPlayerDamage > 0.0) {
            output.append(BossTrackerTranslations.component(
                language,
                "message.boss_contribution_tracker.report.non_player_damage",
                ChatFormatting.DARK_GRAY,
                formatDamage(record.nonPlayerDamage))).append("\n");
        }
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.total_damage",
            ChatFormatting.RED,
            formatDamage(record.getTotalDamage())));
        return output;
    }

    public static String renderLiveSession(BossDamageSession session) {
        return renderLiveSession(session, BossTrackerTranslations.DEFAULT_LANGUAGE);
    }

    public static String renderLiveSession(BossDamageSession session, String language) {
        return renderLiveSessionComponent(session, language).getString();
    }

    public static MutableComponent renderLiveSessionComponent(
        BossDamageSession session,
        String language
    ) {
        MutableComponent output = Component.empty();
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.live.title",
            ChatFormatting.GOLD,
            session.getBossName(),
            session.getBossType())).append("\n");
        long now = server != null ? server.getTickCount() : session.getStartTick();
        long elapsedSeconds = Math.max(0, (now - session.getStartTick()) / 20);
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.live.duration",
            ChatFormatting.AQUA,
            formatDuration((int) elapsedSeconds, language))).append("\n");
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.ranking",
            ChatFormatting.GREEN)).append("\n");

        List<BossFightRecord.PlayerDamageEntry> entries = session.getLiveEntries();
        if (entries.isEmpty()) {
            output.append(BossTrackerTranslations.component(
                language,
                "message.boss_contribution_tracker.report.no_player_damage",
                ChatFormatting.GRAY)).append("\n");
        } else {
            int rank = 1;
            for (BossFightRecord.PlayerDamageEntry entry : entries) {
                output.append(BossTrackerTranslations.component(
                    language,
                    "message.boss_contribution_tracker.report.player_damage",
                    ChatFormatting.AQUA,
                    rank++,
                    entry.name,
                    formatDamage(entry.damage),
                    formatDamage(entry.effectiveDamageTaken),
                    formatTargetDuration(entry.targetTicks, language))).append("\n");
            }
        }
        output.append(BossTrackerTranslations.component(
            language,
            "message.boss_contribution_tracker.report.non_player_damage",
            ChatFormatting.DARK_GRAY,
            formatDamage(session.getNonPlayerDamage())));
        return output;
    }
}
