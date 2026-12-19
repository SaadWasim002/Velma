package com.velma.service;

import com.velma.core.Snapshot.Series;
import com.velma.core.Snapshot.Span;
import com.velma.core.Snapshot.Trace;
import com.velma.core.Snapshot.Window;

import java.util.List;

// Report the observations used for replay without inferring a failing service.
record WindowSummary(long startMs, long endMs, int requests, long checkoutErrors, long paymentErrors,
                     List<String> partialTraceIds, int metricSeries, List<String> staleMetrics) {

    static WindowSummary of(Window window) {
        var partial = window.traces().stream()
                .filter(t -> !t.hasServer("checkout") || !t.hasServer("payment"))
                .map(Trace::traceId).toList();
        var stale = window.metrics().stream().filter(s -> stale(s, window.endMs()))
                .map(s -> s.metric() + " " + s.labels()).toList();
        return new WindowSummary(window.startMs(), window.endMs(), window.traces().size(),
                failures(window, "checkout"), failures(window, "payment"),
                partial, window.metrics().size(), stale);
    }

    private static boolean stale(Series series, long endMs) {
        // The demo exports Kafka readings every 10 seconds and span counters every minute.
        long expectedInterval = series.metric().startsWith("kafka_") ? 10_000 : 60_000;
        return series.samples().isEmpty()
                || endMs - series.samples().getLast().timestampMs() > expectedInterval * 2;
    }

    private static long failures(Window window, String service) {
        return window.traces().stream()
                .filter(t -> t.spans().stream().anyMatch(s -> failedServer(s, service)))
                .count();
    }

    private static boolean failedServer(Span span, String service) {
        return service.equals(span.service()) && "SERVER".equals(span.kind())
                && ("ERROR".equals(span.status()) || span.errorCode() != null);
    }
}
