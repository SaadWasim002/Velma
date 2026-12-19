package com.velma.evaluator;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.*;

class PaymentFlagTest {
    @Test
    void restoresOriginalBytesEvenWhenOrderGenerationFails(@TempDir Path directory) throws Exception {
        Path file = directory.resolve("demo.flagd.json");
        String flags = """
                {"flags":{"paymentFailure":{"defaultVariant":"off","variants":{"off":0,"100%":1}}}}
                """;
        Files.writeString(file, flags);
        HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/ofrep/v1/evaluate/flags/paymentFailure", exchange -> {
            try (exchange) {
                var current = DemoHttp.JSON.readTree(file.toFile());
                var variant = current.at("/flags/paymentFailure/defaultVariant");
                byte[] response = DemoHttp.JSON.writeValueAsBytes(java.util.Map.of("variant", variant));
                exchange.sendResponseHeaders(200, response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        try {
            IOException failure = assertThrows(IOException.class, () -> {
                try (var flag = new PaymentFlag(file, server.getAddress().getPort())) {
                    flag.enable("100%");
                    assertEquals("100%", DemoHttp.JSON.readTree(file.toFile())
                            .at("/flags/paymentFailure/defaultVariant").asText());
                    throw new IOException("order failed");
                }
            });
            assertEquals("order failed", failure.getMessage());
            assertEquals(0, failure.getSuppressed().length);
            assertEquals(flags, Files.readString(file));
        } finally {
            server.stop(0);
        }
    }
}
