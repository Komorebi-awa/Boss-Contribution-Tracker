package com.komorebi.boss_contribution_tracker.event;

import com.komorebi.boss_contribution_tracker.BossDamageTrackerMod;
import com.komorebi.boss_contribution_tracker.command.BossTrackCommand;
import com.komorebi.boss_contribution_tracker.tracker.BossDamageDisplay;
import com.komorebi.boss_contribution_tracker.tracker.BossDamageTracker;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDamageEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStartedEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/**
 * FORGE bus 事件监听器（游戏运行期事件）。
 * 全部逻辑都在服务端生效：物理客户端即使装了本模组也不会做任何事。
 */
@Mod.EventBusSubscriber(modid = BossDamageTrackerMod.MOD_ID)
public final class ModEventHandlers {

    private ModEventHandlers() {
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDamage(LivingDamageEvent event) {
        // LOWEST：若伤害被其他 mod 取消（优先级更高的 handler 已 setCanceled），
        // 本监听器不会收到事件，避免把"未实际生效"的伤害计入统计。
        BossDamageTracker.onLivingDamage(event);
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onLivingDeath(LivingDeathEvent event) {
        BossDamageTracker.onLivingDeath(event);
    }

    @SubscribeEvent
    public static void onServerStarted(ServerStartedEvent event) {
        BossDamageTracker.onServerStarted(event.getServer());
    }

    @SubscribeEvent
    public static void onServerStopping(ServerStoppingEvent event) {
        BossDamageTracker.onServerStopping();
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        BossDamageTracker.onServerStopped();
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent event) {
        if (event.phase == TickEvent.Phase.END) {
            BossDamageTracker.onServerTick(event.getServer());
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedIn(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            MinecraftServer server = player.getServer();
            if (server != null) {
                BossDamageDisplay.onPlayerLoggedIn(server, player);
            }
        }
    }

    @SubscribeEvent
    public static void onPlayerLoggedOut(PlayerEvent.PlayerLoggedOutEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) {
            BossDamageDisplay.onPlayerLoggedOut(player);
        }
    }

    @SubscribeEvent
    public static void onRegisterCommands(RegisterCommandsEvent event) {
        BossTrackCommand.register(event.getDispatcher());
    }
}
