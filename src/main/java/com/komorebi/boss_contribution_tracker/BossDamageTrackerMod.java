package com.komorebi.boss_contribution_tracker;

import com.komorebi.boss_contribution_tracker.config.BossTrackerConfig;
import net.minecraftforge.fml.IExtensionPoint;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.network.NetworkConstants;

@Mod(BossDamageTrackerMod.MOD_ID)
public class BossDamageTrackerMod {

    public static final String MOD_ID = "boss_contribution_tracker";
    public static final String MOD_NAME = "Boss Contribution Tracker";

    public BossDamageTrackerMod() {
        // 服务端模组：客户端不需要安装本模组。声明 DisplayTest 为 IGNORESERVERONLY，
        // 使未安装本模组的客户端连接本服务端时不会显示"服务端不兼容"红叉。
        ModLoadingContext.get().registerExtensionPoint(
            IExtensionPoint.DisplayTest.class,
            () -> new IExtensionPoint.DisplayTest(() -> NetworkConstants.IGNORESERVERONLY, (remote, isServer) -> true)
        );

        // 注册 COMMON 配置（白名单/黑名单/超时等）。
        BossTrackerConfig.register();
    }
}
