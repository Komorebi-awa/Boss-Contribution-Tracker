package com.komorebi.boss_contribution_tracker.config;

import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.fml.ModLoadingContext;
import net.minecraftforge.fml.config.ModConfig;
import org.apache.commons.lang3.tuple.Pair;

import java.util.List;

/**
 * Forge COMMON 配置。所有 Boss 判定相关的参数都在这里，服务端管理员可修改。
 *
 * 判定优先级（与需求 specs.boss_detection 对应）：
 *  1. blacklist 先于一切 —— 命中黑名单的实体类型永远不算 Boss；
 *  2. whitelist 非空时 —— 只有白名单内的实体类型算 Boss（tag 判定被旁路）；
 *  3. 默认 —— 通过 forge:bosses / c:bosses 两个实体类型标签判定。
 */
public class BossTrackerConfig {

    public static final ForgeConfigSpec SPEC;
    public static final Common COMMON;

    static {
        Pair<Common, ForgeConfigSpec> pair = new ForgeConfigSpec.Builder().configure(Common::new);
        COMMON = pair.getLeft();
        SPEC = pair.getRight();
    }

    public static class Common {

        public final ForgeConfigSpec.BooleanValue enableTracking;

        public final ForgeConfigSpec.ConfigValue<List<? extends String>> bossWhitelist;
        public final ForgeConfigSpec.ConfigValue<List<? extends String>> bossBlacklist;

        public final ForgeConfigSpec.IntValue lostTargetTimeoutSeconds;

        public Common(ForgeConfigSpec.Builder builder) {
            builder.push("boss_detection");
            this.bossWhitelist = builder
                .comment(
                    "Works in UNION with boss tags: entities matching either the whitelist OR boss tags count as bosses.",
                    "白名单：留空表示不使用白名单；一旦填写，只有这些实体类型会被判定为 Boss。"
                )
                .defineListAllowEmpty("whitelist", List.of(),
                    obj -> obj instanceof String s && s.contains(":"));
            this.bossBlacklist = builder
                .comment(
                    "Entity type ids to exclude from boss detection, even if they match a boss tag or the whitelist.",
                    "黑名单：命中的实体类型永远不算 Boss（优先级最高）。"
                )
                .defineListAllowEmpty("blacklist", List.of(),
                    obj -> obj instanceof String s && s.contains(":"));
            builder.pop();

            builder.push("tracking");
            this.enableTracking = builder
                .comment("Master switch for the whole boss damage tracker.", "总开关。")
                .define("enableTracking", true);
            this.lostTargetTimeoutSeconds = builder
                .comment(
                    "If a boss keeps having no target (aggro) for this many seconds, the running fight stats are force-ended and output.",
                    "Boss 丢失仇恨超过该秒数后，统计强制结束并输出结果。"
                )
                .defineInRange("lostTargetTimeoutSeconds", 5, 1, 3600);
            builder.pop();
        }
    }

    public static void register() {
        ModLoadingContext.get().registerConfig(ModConfig.Type.COMMON, SPEC);
    }
}
