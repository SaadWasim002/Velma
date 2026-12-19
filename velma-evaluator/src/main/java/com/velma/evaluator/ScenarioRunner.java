package com.velma.evaluator;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.velma.evaluator.CheckoutTraffic.Batch;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Set;
import java.util.UUID;

import static com.velma.evaluator.DemoHttp.JSON;

public final class ScenarioRunner {
    record Run(UUID incidentId, String variant, int rate, Batch reference, Batch observation) {}

    public static void main(String[] args) throws Exception {
        if (args.length == 2 && args[0].equals("export")) {
            new SnapshotExporter().export(UUID.fromString(args[1]));
            return;
        }
        if (args.length != 4 || !Set.of("off", "50%", "100%").contains(args[2])) {
            throw new IllegalArgumentException("Expected DEMO_PATH FLAGD_OFREP_PORT off|50%|100% 12|24");
        }
        Path demo = Path.of(args[0]);
        int port = Integer.parseInt(args[1]);
        String variant = args[2];
        int rate = Integer.parseInt(args[3]);
        var protocol = JSON.readTree(Path.of("evaluation/protocol.json").toFile()).required("runnerOnly");
        if (!protocol.required("ordersPerMinute").valueStream().anyMatch(node -> node.intValue() == rate)) {
            throw new IllegalArgumentException("Unsupported request rate");
        }
        var people = JSON.readTree(demo.resolve("src/load-generator/people.json").toFile());
        CheckoutTraffic traffic = new CheckoutTraffic((ObjectNode) people.required(0));
        Path state = Files.createDirectories(Path.of("runner-state"));
        try (var file = FileChannel.open(state.resolve("checkout.lock"), StandardOpenOption.CREATE,
                StandardOpenOption.WRITE);
             var lock = file.tryLock()) {
            if (lock == null) throw new IOException("Another checkout capture is running");
            Batch reference;
            Batch observation;
            try (var flag = new PaymentFlag(demo.resolve("src/flagd/demo.flagd.json"), port)) {
                if (traffic.order(true).httpStatus() != 200 && traffic.order(true).httpStatus() != 200) {
                    throw new IOException("Warm-up checkout failed twice");
                }
                System.out.println("Starting healthy reference");
                reference = traffic.run(protocol.required("healthyReferenceSeconds").asInt(), rate);
                if (reference.failures() != 0) {
                    Path attempt = state.resolve("failed-reference-" + UUID.randomUUID() + ".json");
                    Files.write(attempt, JSON.writeValueAsBytes(reference), StandardOpenOption.CREATE_NEW);
                    throw new IOException("Unhealthy reference. Inspect trace IDs in " + attempt);
                }
                flag.enable(variant);
                System.out.println("Starting observation with paymentFailure " + variant);
                observation = traffic.run(protocol.required("observationSeconds").asInt(), rate);
            }
            UUID id = UUID.randomUUID();
            var run = new Run(id, variant, rate, reference, observation);
            Files.write(state.resolve(id + ".json"), JSON.writeValueAsBytes(run), StandardOpenOption.CREATE_NEW);
            System.out.println("Saved order IDs for " + id + ". Checking recovery");
            verifyRecovery(traffic, protocol.required("minRecoverySeconds").asInt(),
                    protocol.required("recoveryTimeoutSeconds").asInt());
            new SnapshotExporter().export(id);
        }
    }

    private static void verifyRecovery(CheckoutTraffic traffic, int minimum, int timeout) throws Exception {
        long deadline = System.currentTimeMillis() + 1000L * timeout;
        Thread.sleep(1000L * minimum);
        while (traffic.order(true).httpStatus() != 200) {
            if (System.currentTimeMillis() >= deadline) throw new IOException("Checkout recovery timeout");
            Thread.sleep(5000);
        }
        long recovered = System.currentTimeMillis();
        var metrics = new PrometheusClient();
        while (System.currentTimeMillis() < deadline) {
            Thread.sleep(5000);
            if (metrics.drainedSince(recovered)) {
                System.out.println("Recovery succeeded and both order consumers drained");
                return;
            }
        }
        throw new IOException("Kafka recovery timeout");
    }
}
