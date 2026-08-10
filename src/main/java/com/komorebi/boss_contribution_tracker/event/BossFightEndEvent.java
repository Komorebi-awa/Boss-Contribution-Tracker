package com.komorebi.boss_contribution_tracker.event;

import com.komorebi.boss_contribution_tracker.data.BossFightRecord;
import net.neoforged.bus.api.Event;

/**
 * Posted on the NeoForge game event bus when a tracked fight ends.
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
