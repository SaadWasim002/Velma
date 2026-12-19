package com.velma.service;

import com.velma.core.Snapshot;
import com.velma.core.Snapshot.*;
import com.velma.core.SnapshotStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.web.server.ResponseStatusException;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class ReplayControllerTest {
    @Test
    void keepsPartialTracesVisibleAndCountsRetriesOnlyOnce(@TempDir Path root) throws IOException {
        var id = UUID.randomUUID();
        var first = new Span("first", "", "payment", "charge", "SERVER", 100, 10, "ERROR", null);
        var retry = new Span("retry", "", "payment", "charge", "SERVER", 150, 10, "ERROR", null);
        var trace = new Trace("trace", 2000, "US", List.of(first, retry));
        var missing = new Trace("lost", 3000, "international", List.of());
        var lag = new Series("kafka_consumer_group_members", "members", Map.of(), List.of(new Sample(2000, 0)));
        var window = new Window(2000, 92000, List.of(trace, missing), List.of(lag));
        new SnapshotStore(root).save(new Snapshot(id, new Window(1, 2000, List.of(), List.of()), window));

        var api = new ReplayController(root);
        assertEquals(List.of(id.toString()), api.list());
        var replay = api.replay(id).observation();
        assertEquals(2, replay.requests());
        assertEquals(1, replay.paymentErrors());
        assertEquals(1, replay.staleMetrics().size());
        assertEquals(List.of("trace", "lost"), replay.partialTraceIds());
        assertEquals(retry, api.span(id, "trace", "retry"));
        assertThrows(ResponseStatusException.class, () -> api.span(id, "lost", "retry"));
        assertThrows(ResponseStatusException.class, () -> api.snapshot(UUID.randomUUID()));
    }
}
