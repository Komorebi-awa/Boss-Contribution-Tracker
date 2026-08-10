package com.komorebi.boss_contribution_tracker.command;

import com.komorebi.boss_contribution_tracker.data.BossFightRecord;
import com.komorebi.boss_contribution_tracker.localization.BossTrackerTranslations;
import com.komorebi.boss_contribution_tracker.tracker.BossDamageDisplay;
import com.komorebi.boss_contribution_tracker.tracker.BossDamageSession;
import com.komorebi.boss_contribution_tracker.tracker.BossDamageTracker;
import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.util.List;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Query commands for active and completed boss fights.
 */
public final class BossTrackCommand {

    private BossTrackCommand() {
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("bosstrack")
            .then(Commands.literal("query")
                .executes(context -> query(context.getSource(), null))
                .then(Commands.argument("player", StringArgumentType.word())
                    .executes(context -> query(
                        context.getSource(), StringArgumentType.getString(context, "player")))))
            .then(Commands.literal("history")
                .executes(context -> history(context.getSource(), 5))
                .then(Commands.argument("count", IntegerArgumentType.integer(1, 20))
                    .executes(context -> history(
                        context.getSource(), IntegerArgumentType.getInteger(context, "count")))))
            .then(Commands.literal("display")
                .executes(context -> display(context.getSource(), null))
                .then(Commands.argument("enabled", BoolArgumentType.bool())
                    .executes(context -> display(
                        context.getSource(), BoolArgumentType.getBool(context, "enabled")))))
            .then(Commands.literal("clear")
                .requires(source -> source.hasPermission(2))
                .executes(context -> clear(context.getSource())))
            .executes(context -> help(context.getSource())));
    }

    private static int help(CommandSourceStack source) {
        String language = BossTrackerTranslations.getLanguage(source);
        source.sendSuccess(() -> BossTrackerTranslations.component(
            language, "command.boss_contribution_tracker.help", ChatFormatting.GOLD), false);
        return 1;
    }

    private static int query(CommandSourceStack source, String player) {
        String language = BossTrackerTranslations.getLanguage(source);
        MinecraftServer server = source.getServer();
        MutableComponent output = Component.empty();
        output.append(BossTrackerTranslations.component(
            language, "command.boss_contribution_tracker.query.title", ChatFormatting.GOLD)).append("\n");

        boolean anyActive = false;
        for (BossDamageSession session : BossDamageTracker.getActiveSessions()) {
            if (player != null && !session.hasPlayer(player)) {
                continue;
            }
            anyActive = true;
            output.append(BossDamageTracker.renderLiveSessionComponent(session, language)).append("\n\n");
        }
        if (!anyActive) {
            output.append(BossTrackerTranslations.component(
                language,
                "command.boss_contribution_tracker.query.no_active",
                ChatFormatting.YELLOW)).append("\n");
        }

        List<BossFightRecord> history = BossDamageTracker.getFightHistory(server);
        int shown = 0;
        for (BossFightRecord record : history) {
            if (shown >= 5) {
                break;
            }
            if (player != null && !record.mentionsPlayer(player)) {
                continue;
            }
            shown++;
            output.append(BossTrackerTranslations.component(
                language,
                "command.boss_contribution_tracker.query.history_entry",
                ChatFormatting.YELLOW,
                record.bossName,
                record.getEndReasonText(language),
                BossDamageTracker.formatDamage(record.getTotalDamage()),
                BossDamageTracker.formatDuration(record.getDurationSeconds(), language))).append("\n");
        }

        source.sendSuccess(() -> output, false);
        return 1;
    }

    private static int history(CommandSourceStack source, int count) {
        String language = BossTrackerTranslations.getLanguage(source);
        List<BossFightRecord> history = BossDamageTracker.getFightHistory(source.getServer());
        if (history.isEmpty()) {
            source.sendSuccess(() -> BossTrackerTranslations.component(
                language,
                "command.boss_contribution_tracker.history.empty",
                ChatFormatting.YELLOW), false);
            return 1;
        }

        int recordCount = Math.min(count, history.size());
        MutableComponent output = Component.empty();
        output.append(BossTrackerTranslations.component(
            language,
            "command.boss_contribution_tracker.history.title",
            ChatFormatting.GOLD,
            recordCount)).append("\n");
        for (int index = 0; index < recordCount; index++) {
            BossFightRecord record = history.get(index);
            output.append(BossTrackerTranslations.component(
                language,
                "command.boss_contribution_tracker.history.entry",
                ChatFormatting.GOLD,
                index + 1,
                record.bossName,
                record.bossType,
                record.getEndReasonText(language),
                BossDamageTracker.formatDamage(record.getTotalDamage()),
                BossDamageTracker.formatDuration(record.getDurationSeconds(), language))).append("\n");
            for (BossFightRecord.PlayerDamageEntry entry : record.players) {
                output.append(BossTrackerTranslations.component(
                    language,
                    "command.boss_contribution_tracker.history.player_damage",
                    ChatFormatting.AQUA,
                    entry.name,
                    BossDamageTracker.formatDamage(entry.damage),
                    BossDamageTracker.formatDamage(entry.effectiveDamageTaken),
                    BossDamageTracker.formatTargetDuration(entry.targetTicks, language))).append("\n");
            }
            if (record.nonPlayerDamage > 0.0) {
                output.append(BossTrackerTranslations.component(
                    language,
                    "command.boss_contribution_tracker.history.non_player_damage",
                    ChatFormatting.DARK_GRAY,
                    BossDamageTracker.formatDamage(record.nonPlayerDamage))).append("\n");
            }
        }

        source.sendSuccess(() -> output, false);
        return 1;
    }

    private static int display(CommandSourceStack source, Boolean enabled) {
        String language = BossTrackerTranslations.getLanguage(source);
        if (!(source.getEntity() instanceof ServerPlayer player)) {
            source.sendFailure(BossTrackerTranslations.component(
                language,
                "command.boss_contribution_tracker.display.player_only",
                ChatFormatting.RED));
            return 0;
        }

        boolean displayEnabled = enabled != null ? enabled : BossDamageDisplay.isEnabled(player);
        if (enabled != null) {
            BossDamageDisplay.setEnabled(source.getServer(), player, enabled);
        }

        String translationKey = displayEnabled
            ? "command.boss_contribution_tracker.display.enabled"
            : "command.boss_contribution_tracker.display.disabled";
        ChatFormatting color = displayEnabled ? ChatFormatting.GREEN : ChatFormatting.RED;
        source.sendSuccess(() -> BossTrackerTranslations.component(
            language, translationKey, color), false);
        return 1;
    }

    private static int clear(CommandSourceStack source) {
        BossDamageTracker.clearHistory(source.getServer());
        String language = BossTrackerTranslations.getLanguage(source);
        source.sendSuccess(() -> BossTrackerTranslations.component(
            language,
            "command.boss_contribution_tracker.clear.success",
            ChatFormatting.GREEN), true);
        return 1;
    }
}
