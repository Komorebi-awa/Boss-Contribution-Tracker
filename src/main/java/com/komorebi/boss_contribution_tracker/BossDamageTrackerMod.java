package com.komorebi.boss_contribution_tracker;

import com.komorebi.boss_contribution_tracker.config.BossTrackerConfig;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;

@Mod(BossDamageTrackerMod.MOD_ID)
public class BossDamageTrackerMod {

    public static final String MOD_ID = "boss_contribution_tracker";
    public static final String MOD_NAME = "Boss Contribution Tracker";

    public BossDamageTrackerMod(ModContainer modContainer) {
        modContainer.registerConfig(ModConfig.Type.COMMON, BossTrackerConfig.SPEC);
    }
}
