package com.velma.evaluator;

import com.velma.core.Snapshot;
import com.velma.core.Snapshot.Trace;
import com.velma.core.Snapshot.Window;
import com.velma.core.SnapshotStore;
import com.velma.evaluator.CheckoutTraffic.Batch;
import com.velma.evaluator.ScenarioRunner.Run;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.UUID;

final class SnapshotExporter {
    private final JaegerClient jaeger = new JaegerClient();
    private final PrometheusClient prometheus = new PrometheusClient();

    void export(UUID id) throws IOException, InterruptedException {
        Path source = Path.of("runner-state", id + ".json");
        Run run = DemoHttp.JSON.readValue(source.toFile(), Run.class);
        if (!run.incidentId().equals(id)) throw new IOException("Run ID mismatch");

        Snapshot snapshot = new Snapshot(id, capture(run.reference()), capture(run.observation()));
        SnapshotStore store = new SnapshotStore(Path.of("captures"));
        store.save(snapshot);
        if (!snapshot.equals(store.load(id))) throw new IOException("Snapshot failed round trip");
        System.out.println("Verified captures/" + id);
    }

    private Window capture(Batch batch) throws IOException, InterruptedException {
        var series = prometheus.fetch(batch.startMs(), batch.endMs());
        if (series.isEmpty()) throw new IOException("Prometheus returned no telemetry");
        var traces = new ArrayList<Trace>();
        for (var order : batch.orders()) {
            traces.add(jaeger.fetch(order));
        }
        long complete = traces.stream().filter(t -> t.hasServer("checkout") && t.hasServer("payment")).count();
        System.out.printf("%d/%d traces with checkout and payment, %d metric series%n",
                complete, traces.size(), series.size());
        if (traces.stream().allMatch(t -> t.spans().isEmpty())) {
            throw new IOException("No trace data. Check Jaeger retention and trace propagation");
        }
        return new Window(batch.startMs(), batch.endMs(), traces, series);
    }
}
