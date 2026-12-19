package com.velma.evaluator;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;

import static com.velma.evaluator.DemoHttp.*;

final class PaymentFlag implements AutoCloseable {
    private final Path file;
    private final String endpoint;
    private final byte[] original;
    private byte[] active;

    PaymentFlag(Path file, int port) throws Exception {
        this.file = file;
        endpoint = "http://localhost:" + port + "/ofrep/v1/evaluate/flags/paymentFailure";
        original = Files.readAllBytes(file);
        active = original;
        if (!"off".equals(JSON.readTree(original).at("/flags/paymentFailure/defaultVariant").asText())) {
            throw new IOException("Start with paymentFailure off");
        }
        await("off");
    }

    void enable(String variant) throws Exception {
        if (variant.equals("off")) return;
        var flags = JSON.readTree(original);
        ObjectNode flag = (ObjectNode) flags.at("/flags/paymentFailure");
        if (!flag.path("variants").has(variant)) throw new IOException("Unavailable variant");
        flag.put("defaultVariant", variant);
        replace(JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(flags));
        await(variant);
    }

    private void replace(byte[] bytes) throws IOException {
        Path temporary = Files.createTempFile(file.getParent(), "velma-", ".tmp");
        try {
            Files.write(temporary, bytes);
            if (!Arrays.equals(Files.readAllBytes(file), active)) {
                throw new IOException("Flag configuration changed externally");
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            active = bytes;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void await(String variant) throws Exception {
        var body = JSON.createObjectNode();
        body.putObject("context").put("targetingKey", "velma");
        for (int attempt = 0; attempt < 20; attempt++) {
            var result = JSON.readTree(requireOk(post(endpoint, body)));
            if (variant.equals(result.path("variant").asText())) return;
            Thread.sleep(500);
        }
        throw new IOException("flagd did not confirm paymentFailure " + variant);
    }

    @Override
    public void close() throws Exception {
        if (active != original) replace(original);
        await("off");
    }
}
