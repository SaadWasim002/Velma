package com.velma.evaluator;

import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static com.velma.evaluator.DemoHttp.*;

final class CheckoutTraffic {
    record Order(String traceId, long requestMs, String destination, int httpStatus) {}
    record Batch(long startMs, long endMs, List<Order> orders) {
        long failures() {
            return orders.stream().filter(order -> order.httpStatus() != 200).count();
        }
    }

    private final ObjectNode customer;

    CheckoutTraffic(ObjectNode customer) {
        this.customer = customer;
    }

    Order order(boolean domestic) throws IOException, InterruptedException {
        String user = UUID.randomUUID().toString();
        ObjectNode cart = JSON.createObjectNode().put("userId", user);
        cart.putObject("item").put("productId", "HQTGWGPNH4").put("quantity", 1);
        requireOk(post("http://localhost:8080/api/cart", cart));

        ObjectNode body = customer.deepCopy().put("userId", user);
        body.withObject("/address").put("country", domestic ? "US" : "Canada");
        String trace = UUID.randomUUID().toString().replace("-", "");
        String parent = UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        var request = post("http://localhost:8080/api/checkout", body)
                .header("traceparent", "00-" + trace + "-" + parent + "-01");
        long start = System.currentTimeMillis();
        int status = send(request).statusCode();
        if (status != 200 && status != 422 && status != 500) {
            throw new IOException("Unexpected checkout status " + status);
        }
        return new Order(trace, start, domestic ? "US" : "international", status);
    }

    Batch run(int seconds, int rate) throws Exception {
        long start = System.currentTimeMillis();
        long end = start + seconds * 1000L;
        List<Future<Order>> pending = new ArrayList<>();
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            int index = 0;
            for (long next = start; next < end; next += 60_000 / rate) {
                Thread.sleep(Duration.ofMillis(next - System.currentTimeMillis()));
                boolean domestic = index++ % 2 == 0;
                pending.add(executor.submit(() -> order(domestic)));
            }
            Thread.sleep(Duration.ofMillis(end - System.currentTimeMillis()));
        }
        List<Order> orders = new ArrayList<>();
        for (var future : pending) {
            Order order = future.get();
            if (order.requestMs() >= end) throw new IOException("Order outside capture window");
            orders.add(order);
        }
        Batch batch = new Batch(start, end, orders);
        System.out.printf("%d orders, %d unsuccessful%n", orders.size(), batch.failures());
        return batch;
    }
}
