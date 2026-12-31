package com.github.bfalmeida.photosync.service;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class SyncEventBusTest {

    @Test
    void publishLogDeliversEventToAllSubscribers() {
        SyncEventBus bus = new SyncEventBus();
        List<SyncEventBus.SyncEvent> first = new ArrayList<>();
        List<SyncEventBus.SyncEvent> second = new ArrayList<>();
        bus.subscribe(first::add);
        bus.subscribe(second::add);

        bus.publishLog("sync started");

        assertThat(first).hasSize(1);
        assertThat(second).isEqualTo(first);
        SyncEventBus.SyncEvent event = first.get(0);
        assertThat(event.type()).isEqualTo(SyncEventBus.EventType.LOG);
        assertThat(event.data()).isNull();
        assertThat(event.message()).isEqualTo("sync started");
    }

    @Test
    void publishProgressIncludesCounters() {
        SyncEventBus bus = new SyncEventBus();
        List<SyncEventBus.SyncEvent> events = new ArrayList<>();
        bus.subscribe(events::add);

        bus.publishProgress(50, 4, 1, 2);

        assertThat(events).hasSize(1);
        SyncEventBus.SyncEvent event = events.get(0);
        assertThat(event.type()).isEqualTo(SyncEventBus.EventType.PROGRESS);
        assertThat(event.message()).isNull();
        assertThat(event.data()).isInstanceOf(SyncEventBus.ProgressData.class);
        SyncEventBus.ProgressData progress = (SyncEventBus.ProgressData) event.data();
        assertThat(progress.percent()).isEqualTo(50);
        assertThat(progress.copied()).isEqualTo(4);
        assertThat(progress.skipped()).isEqualTo(1);
        assertThat(progress.errors()).isEqualTo(2);
    }

    @Test
    void publishAcceptsExplicitTypeDataAndMessage() {
        SyncEventBus bus = new SyncEventBus();
        List<SyncEventBus.SyncEvent> events = new ArrayList<>();
        bus.subscribe(events::add);

        bus.publish(SyncEventBus.EventType.COMPLETE, "summary", "done");

        assertThat(events).containsExactly(
                new SyncEventBus.SyncEvent(
                        SyncEventBus.EventType.COMPLETE, "summary", "done"));
    }
}
