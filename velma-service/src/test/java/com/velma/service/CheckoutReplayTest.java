package com.velma.service;

import com.velma.core.Snapshot;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class CheckoutReplayTest {
    @Test
    void bundledIncidentsResolveActualCheckoutToPaymentCalls() throws IOException {
        var replay = new ReplayController(Path.of("../evaluation/datasets"));
        var ids = replay.list();
        assertFalse(ids.isEmpty());
        for (String rawId : ids) {
            var id = UUID.fromString(rawId);
            var result = replay.replay(id);
            assertEquals(0, result.reference().checkoutErrors());
            assertEquals(0, result.reference().paymentErrors());
            assertEquals(result.observation().checkoutErrors(), result.observation().paymentErrors());
            assertTrue(result.observation().requests() >= 8);
            assertTrue(result.reference().partialTraceIds().isEmpty());
            assertTrue(result.observation().partialTraceIds().isEmpty());

            Snapshot data = replay.snapshot(id);
            assertTrue(data.observation().metrics().stream()
                    .anyMatch(series -> series.metric().equals("kafka_consumer_group_members")));
            for (var trace : data.observation().traces()) {
                var payment = trace.spans().stream()
                        .filter(s -> "payment".equals(s.service()) && "SERVER".equals(s.kind()))
                        .findFirst().orElseThrow();
                assertTrue(trace.spans().stream().anyMatch(s -> "checkout".equals(s.service())
                        && "CLIENT".equals(s.kind()) && s.spanId().equals(payment.parentSpanId())));
            }
        }
    }
}
