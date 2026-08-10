package com.komorebi.boss_contribution_tracker.tracker;

import com.komorebi.boss_contribution_tracker.data.BossFightRecord;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.numbers.FixedFormat;
import net.minecraft.network.protocol.game.ClientboundResetScorePacket;
import net.minecraft.network.protocol.game.ClientboundSetDisplayObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetObjectivePacket;
import net.minecraft.network.protocol.game.ClientboundSetScorePacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.scores.DisplaySlot;
import net.minecraft.world.scores.Objective;
import net.minecraft.world.scores.Scoreboard;
import net.minecraft.world.scores.criteria.ObjectiveCriteria;

/**
 * Sends a private sidebar objective to players who enable the live display.
 */
public final class BossDamageDisplay {

    private static final int MAX_ROWS = 5;
    private static final int REFRESH_INTERVAL_TICKS = 20;
    private static final Set<UUID> ENABLED_PLAYERS = new HashSet<>();
    private static final Map<UUID, DisplayState> DISPLAY_STATES = new HashMap<>();

    private BossDamageDisplay() {
    }

    public static void reset() {
        ENABLED_PLAYERS.clear();
        DISPLAY_STATES.clear();
    }

    public static boolean isEnabled(ServerPlayer player) {
        return ENABLED_PLAYERS.contains(player.getUUID());
    }

    public static void setEnabled(MinecraftServer server, ServerPlayer player, boolean enabled) {
        if (enabled) {
            ENABLED_PLAYERS.add(player.getUUID());
            refreshPlayer(server, player);
        } else {
            ENABLED_PLAYERS.remove(player.getUUID());
            hideDisplay(server, player);
        }
    }

    public static void onServerTick(MinecraftServer server, int tickCount) {
        if (tickCount % REFRESH_INTERVAL_TICKS == 0) {
            refreshAll(server);
        }
    }

    public static void refreshAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (isEnabled(player)) {
                refreshPlayer(server, player);
            }
        }
    }

    public static void refreshSession(MinecraftServer server, BossDamageSession session) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!isEnabled(player)) {
                continue;
            }
            BossDamageSession displayedSession = findDisplayedSession(player);
            if (displayedSession != null && displayedSession.getBossId().equals(session.getBossId())) {
                refreshPlayer(server, player);
            }
        }
    }

    public static void onPlayerLoggedIn(MinecraftServer server, ServerPlayer player) {
        if (isEnabled(player)) {
            refreshPlayer(server, player);
        }
    }

    public static void onPlayerLoggedOut(ServerPlayer player) {
        DISPLAY_STATES.remove(player.getUUID());
    }

    public static void clearAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            hideDisplay(server, player);
        }
        reset();
    }

    private static void refreshPlayer(MinecraftServer server, ServerPlayer player) {
        BossDamageSession session = findDisplayedSession(player);
        if (session == null) {
            hideDisplay(server, player);
            return;
        }

        UUID playerId = player.getUUID();
        DisplayState state = DISPLAY_STATES.get(playerId);
        if (state == null) {
            state = createDisplayState(player, session);
            DISPLAY_STATES.put(playerId, state);
            player.connection.send(new ClientboundSetObjectivePacket(
                state.objective, ClientboundSetObjectivePacket.METHOD_ADD));
        } else if (!session.getBossId().equals(state.bossId)) {
            state.bossId = session.getBossId();
            state.objective.setDisplayName(Component.literal(session.getBossName()));
            player.connection.send(new ClientboundSetObjectivePacket(
                state.objective, ClientboundSetObjectivePacket.METHOD_CHANGE));
        }

        player.connection.send(new ClientboundSetDisplayObjectivePacket(
            DisplaySlot.SIDEBAR, state.objective));

        List<DisplayRow> rows = createRows(session);
        if (!rows.equals(state.rows)) {
            updateRows(player, state, rows);
        }
    }

    private static BossDamageSession findDisplayedSession(ServerPlayer player) {
        return BossDamageTracker.getActiveSessions().stream()
            .filter(session -> session.hasPlayer(player.getUUID()))
            .max(Comparator.comparingLong(BossDamageSession::getStartTick))
            .orElse(null);
    }

    private static DisplayState createDisplayState(ServerPlayer player, BossDamageSession session) {
        String compactPlayerId = player.getStringUUID().replace("-", "");
        String objectiveName = "bdt_" + compactPlayerId.substring(0, 12);
        Objective objective = new Objective(
            new Scoreboard(),
            objectiveName,
            ObjectiveCriteria.DUMMY,
            Component.literal(session.getBossName()),
            ObjectiveCriteria.RenderType.INTEGER,
            false,
            null);
        return new DisplayState(objective, session.getBossId());
    }

    private static List<DisplayRow> createRows(BossDamageSession session) {
        List<BossFightRecord.PlayerDamageEntry> entries = session.getLiveEntries();
        List<DisplayRow> rows = new ArrayList<>(MAX_ROWS);
        for (BossFightRecord.PlayerDamageEntry entry : entries) {
            if (entry.damage <= 0.0) {
                continue;
            }
            rows.add(new DisplayRow(entry.name, entry.damage));
            if (rows.size() == MAX_ROWS) {
                break;
            }
        }
        return List.copyOf(rows);
    }

    private static void updateRows(ServerPlayer player, DisplayState state, List<DisplayRow> rows) {
        String objectiveName = state.objective.getName();
        for (int index = 0; index < rows.size(); index++) {
            DisplayRow row = rows.get(index);
            player.connection.send(new ClientboundSetScorePacket(
                rowOwner(index),
                objectiveName,
                MAX_ROWS - index,
                Optional.of(Component.literal(row.playerName())),
                Optional.of(new FixedFormat(Component.literal(
                    BossDamageTracker.formatDamage(row.damage()))))));
        }

        for (int index = rows.size(); index < state.rows.size(); index++) {
            player.connection.send(new ClientboundResetScorePacket(
                rowOwner(index), objectiveName));
        }
        state.rows = rows;
    }

    private static void hideDisplay(MinecraftServer server, ServerPlayer player) {
        DisplayState state = DISPLAY_STATES.remove(player.getUUID());
        if (state == null) {
            return;
        }

        Objective serverSidebar = server.getScoreboard().getDisplayObjective(DisplaySlot.SIDEBAR);
        player.connection.send(new ClientboundSetDisplayObjectivePacket(
            DisplaySlot.SIDEBAR, serverSidebar));
        player.connection.send(new ClientboundSetObjectivePacket(
            state.objective, ClientboundSetObjectivePacket.METHOD_REMOVE));
    }

    private static String rowOwner(int index) {
        return "bdt_row_" + (index + 1);
    }

    private record DisplayRow(String playerName, double damage) {
    }

    private static final class DisplayState {

        private final Objective objective;
        private UUID bossId;
        private List<DisplayRow> rows = List.of();

        private DisplayState(Objective objective, UUID bossId) {
            this.objective = objective;
            this.bossId = bossId;
        }
    }
}
