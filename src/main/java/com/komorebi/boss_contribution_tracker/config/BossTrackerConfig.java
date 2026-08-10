package com.komorebi.boss_contribution_tracker.config;

import java.util.List;
import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Boss detection priority: blacklist, non-empty whitelist, then common tags.
 */
public final class BossTrackerConfig {

    public static final ModConfigSpec SPEC;
    public static final Common COMMON;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();
        COMMON = new Common(builder);
        SPEC = builder.build();
    }

    private BossTrackerConfig() {
    }

    public static final class Common {

        public final ModConfigSpec.BooleanValue enableTracking;
        public final ModConfigSpec.ConfigValue<List<? extends String>> bossWhitelist;
        public final ModConfigSpec.ConfigValue<List<? extends String>> bossBlacklist;
        public final ModConfigSpec.IntValue lostTargetTimeoutSeconds;

        private Common(ModConfigSpec.Builder builder) {
            builder.push("boss_detection");
            bossWhitelist = builder
                .comment(
                    "Works in UNION with boss tags: entities matching either the whitelist OR boss tags count as bosses.",
                    "白名单：与 boss 标签取并集，匹配任意一项即视为 Boss。留空则仅使用标签检测。"
                )
                .defineListAllowEmpty("whitelist", List.of(), () -> "minecraft:wither",
                    value -> value instanceof String id && id.contains(":"));
            bossBlacklist = builder
                .comment(
                    "Entity type ids to exclude from boss detection, even if they match a boss tag or the whitelist.",
                    "黑名单：命中的实体类型永远不算 Boss（优先级最高）。"
                )
                .defineListAllowEmpty("blacklist", List.of(), () -> "minecraft:warden",
                    value -> value instanceof String id && id.contains(":"));
            builder.pop();

            builder.push("tracking");
            enableTracking = builder
                .comment("Master switch for the whole boss damage tracker.", "总开关。")
                .define("enableTracking", true);
            lostTargetTimeoutSeconds = builder
                .comment(
                    "End and output a fight after the boss has no target for this many seconds.",
                    "Boss 丢失仇恨超过该秒数后，统计强制结束并输出结果。"
                )
                .defineInRange("lostTargetTimeoutSeconds", 5, 1, 3600);
            builder.pop();
        }
    }
}
