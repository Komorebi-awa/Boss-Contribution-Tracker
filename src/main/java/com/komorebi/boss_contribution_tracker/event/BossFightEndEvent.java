package com.komorebi.boss_contribution_tracker.event;

import com.komorebi.boss_contribution_tracker.data.BossFightRecord;
import net.minecraftforge.eventbus.api.Event;

/**
 * 一场 Boss 战斗结束（Boss 被击杀 / 丢失仇恨超时 / 离开加载区域 / 服务器停止）时
 * 在 FORGE bus 上触发的自定义事件，供其他模组监听获取战斗统计结果。
 */
public class BossFightEndEvent extends Event {

    private final BossFightRecord record;

    public BossFightEndEvent(BossFightRecord record) {
        this.record = record;
    }

    public BossFightRecord getRecord() {
        return record;
    }
}
