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
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tracks player and non-player damage dealt during boss fights.
 */
public final class BossDamageTracker {

    private static final Logger LOGGER = LoggerFactory.getLogger("BossDamageTracker");
    private static final TagKey<EntityType<?>> COMMON_BOSSES = TagKey.create(
        Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath("c", "bosses"));
    private static final TagKey<EntityType<?>> NEOFORGE_BOSSES = TagKey.create(
        Registries.ENTITY_TYPE, ResourceLocation.fromNamespaceAndPath("neoforge", "bosses"));

    private static final Map<UUID, BossDamageSession> ACTIVE = new HashMap<>();
    private static final List<Consumer<BossFightRecord>> END_LISTENERS = new ArrayList<>();

    private static MinecraftServer server;
    private static BossTrackerData data;
    private static int tickCount;

    private BossDamageTracker() {
    }

    public static void onServerStarted(MinecraftServer currentServer) {
        server = currentServer;
        tickCount = 0;
        ACTIVE.clear();
        BossDamageDisplay.reset();
        data = BossTrackerData.get(currentServer);
        LOGGER.info("[BossDamageTracker] initialized, history entries: {}", data.getFights().size());
    }

    public static void onServerStopping() {
        if (server != null) {
            BossDamageDisplay.clearAll(server);
        }
        for (BossDamageSession session : new ArrayList<>(ACTIVE.values())) {
            endSession(session, "SHUTDOWN");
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

    /**
     * LivingDamageEvent.Post reports the final amount removed from health after reductions.
     */
    public static void onLivingDamage(LivingDamageEvent.Post event) {
        if (server == null || !BossTrackerConfig.COMMON.enableTracking.get()) {
            return;
        }

        float amount = event.getNewDamage();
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
                session = new BossDamageSession(boss, (ServerLevel) boss.level(), server.getTickCount());
                ACTIVE.put(boss.getUUID(), session);
            }
            session.recordPlayerDamage(attacker, amount);
        } else if (session != null) {
            session.recordNonPlayerDamage(amount);
        }

        if (session != null) {
            session.markEngaged();
            BossDamageDisplay.refreshSession(server, session);
        }
    }

    public static void onLivingDeath(LivingDeathEvent event) {
        if (server == null || event.getEntity().level().isClientSide()) {
            return;
        }
        BossDamageSession session = ACTIVE.remove(event.getEntity().getUUID());
        if (session != null) {
            endSession(session, "KILLED");
        }
    }

    public static void onServerTick(MinecraftServer currentServer) {
        if (currentServer != server || !currentServer.isRunning()) {
            return;
        }
        tickCount++;

        if (!ACTIVE.isEmpty()) {
            int timeoutTicks = BossTrackerConfig.COMMON.lostTargetTimeoutSeconds.get() * 20;
            List<BossDamageSession> sessionsToEnd = new ArrayList<>();
            for (BossDamageSession session : ACTIVE.values()) {
                if (session.isEnded()) {
                    continue;
                }

                ServerLevel level = currentServer.getLevel(session.getDimension());
                Entity boss = level == null ? null : level.getEntity(session.getBossId());
                if (boss == null || !boss.isAlive()) {
                    sessionsToEnd.add(session);
                    continue;
                }

                LivingEntity target = boss instanceof Mob mob ? mob.getTarget() : null;
                if (target != null) {
                    session.markEngaged();
                    if (target instanceof Player player) {
                        session.recordTargetTick(player);
                    }
                } else if (session.incrementLostTicks() >= timeoutTicks) {
                    sessionsToEnd.add(session);
                }
            }

            for (BossDamageSession session : sessionsToEnd) {
                endSession(session, resolveTickEndReason(currentServer, session));
            }
        }

        if (tickCount % 1200 == 0 && data != null) {
            data.saveIfDirty();
        }
        BossDamageDisplay.onServerTick(currentServer, tickCount);
    }

    private static String resolveTickEndReason(MinecraftServer currentServer, BossDamageSession session) {
        ServerLevel level = currentServer.getLevel(session.getDimension());
        if (level == null) {
            return "UNLOADED";
        }
        Entity boss = level.getEntity(session.getBossId());
        if (boss == null) {
            return "UNLOADED";
        }
        return boss.isAlive() ? "TARGET_LOST" : "KILLED";
    }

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

        NeoForge.EVENT_BUS.post(new BossFightEndEvent(record));
        for (Consumer<BossFightRecord> listener : List.copyOf(END_LISTENERS)) {
            try {
                listener.accept(record);
            } catch (Exception exception) {
                LOGGER.error("Boss fight end listener failed", exception);
            }
        }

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
                    LOGGER.warn("Failed to send fight result to {}", player.getGameProfile().getName(), exception);
                }
            }
        }
    }

    public static boolean isBoss(Entity entity) {
        return entity != null && !entity.level().isClientSide() && isBossType(entity.getType());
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

    boolean matchesWhitelist = false;
    List<? extends String> whitelist = BossTrackerConfig.COMMON.bossWhitelist.get();
    if (!whitelist.isEmpty()) {
        matchesWhitelist = whitelist.contains(id);
    }

    boolean matchesTag = type.is(COMMON_BOSSES) || type.is(NEOFORGE_BOSSES);

    return matchesWhitelist || matchesTag;
}

    private static Player resolvePlayerAttacker(DamageSource source) {
        if (source == null) {
            return null;
        }
        Entity sourceEntity = source.getEntity();
        Entity directEntity = source.getDirectEntity();
        if (sourceEntity instanceof Player player) {
            return player;
        }
        if (directEntity instanceof Player player) {
            return player;
        }
        if (directEntity instanceof Projectile projectile && projectile.getOwner() instanceof Player player) {
            return player;
        }
        if (sourceEntity instanceof Projectile projectile && projectile.getOwner() instanceof Player player) {
            return player;
        }
        return null;
    }

    private static void recordEffectiveDamageTaken(LivingDamageEvent.Post event, float amount) {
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

    public static boolean isFightActive(UUID bossId) {
        return ACTIVE.containsKey(bossId);
    }

    public static BossDamageSession getActiveSession(UUID bossId) {
        return ACTIVE.get(bossId);
    }

    public static List<BossDamageSession> getActiveSessions() {
        return Collections.unmodifiableList(new ArrayList<>(ACTIVE.values()));
    }

    public static Map<UUID, Double> getActivePlayerDamage(UUID bossId) {
        BossDamageSession session = ACTIVE.get(bossId);
        return session != null ? session.getPlayerDamageSnapshot() : Collections.emptyMap();
    }

    public static double getActiveNonPlayerDamage(UUID bossId) {
        BossDamageSession session = ACTIVE.get(bossId);
        return session != null ? session.getNonPlayerDamage() : 0.0;
    }

    public static List<BossFightRecord> getFightHistory(MinecraftServer currentServer) {
        if (currentServer == null) {
            return Collections.emptyList();
        }
        BossTrackerData trackerData = currentServer == server ? data : BossTrackerData.get(currentServer);
        return trackerData != null ? trackerData.getFights() : Collections.emptyList();
    }

    public static void clearHistory(MinecraftServer currentServer) {
        BossTrackerData trackerData = currentServer == server ? data : BossTrackerData.get(currentServer);
        if (trackerData != null) {
            trackerData.clear();
        }
    }

    public static void addFightEndListener(Consumer<BossFightRecord> listener) {
        END_LISTENERS.add(listener);
    }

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

    private static String renderBestEffectiveDamageTaken(BossFightRecord record, String language) {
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

    public static MutableComponent renderRecordComponent(BossFightRecord record, String language) {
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
            language, "message.boss_contribution_tracker.report.ranking", ChatFormatting.GREEN)).append("\n");

        List<BossFightRecord.PlayerDamageEntry> sorted = new ArrayList<>(record.players);
        sorted.sort(Comparator.comparingDouble((BossFightRecord.PlayerDamageEntry entry) -> entry.damage).reversed());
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

    public static MutableComponent renderLiveSessionComponent(BossDamageSession session, String language) {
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
            language, "message.boss_contribution_tracker.report.ranking", ChatFormatting.GREEN)).append("\n");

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
