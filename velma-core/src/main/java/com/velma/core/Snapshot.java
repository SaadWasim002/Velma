package com.velma.core;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public record Snapshot(UUID incidentId, Window reference, Window observation) {
    public Snapshot {
        Objects.requireNonNull(incidentId);
        if (reference.endMs() > observation.startMs()) {
            throw new IllegalArgumentException("Overlapping incident windows");
        }
    }

    public record Window(long startMs, long endMs, List<Trace> traces, List<Series> metrics) {
        public Window {
            if (startMs >= endMs) throw new IllegalArgumentException("Empty time interval");
            traces = List.copyOf(traces);
            metrics = List.copyOf(metrics);
        }
    }

    public record Trace(String traceId, long requestMs, String destination, List<Span> spans) {
        public Trace {
            spans = List.copyOf(spans);
        }

        public boolean hasServer(String service) {
            return spans.stream().anyMatch(s -> service.equals(s.service()) && "SERVER".equals(s.kind()));
        }
    }

    public record Span(String spanId, String parentSpanId, String service, String operation,
                       String kind, long startNs, long durationNs, String status, String errorCode) {}

    public record Series(String metric, String unit, Map<String, String> labels, List<Sample> samples) {
        public Series {
            labels = Map.copyOf(labels);
            samples = List.copyOf(samples);
        }
    }

    public record Sample(long timestampMs, double value) {}
}
