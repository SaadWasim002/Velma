package com.velma.evaluator;

import com.fasterxml.jackson.databind.JsonNode;
import com.velma.core.Snapshot.Span;
import com.velma.core.Snapshot.Trace;

import java.io.IOException;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static com.velma.evaluator.DemoHttp.*;

final class JaegerClient {
    private static final String ENDPOINT = "http://localhost:8080/jaeger/ui/api/v3/traces/";
    private static final List<String> KINDS = List.of("UNSPECIFIED", "INTERNAL", "SERVER",
            "CLIENT", "PRODUCER", "CONSUMER");
    private static final List<String> STATUS = List.of("UNSET", "OK", "ERROR");
    private static final Set<String> SERVICES = Set.of("frontend-proxy", "frontend", "checkout",
            "cart", "product-catalog", "currency", "shipping", "quote", "payment", "email");
    private static final Set<String> OPERATIONS = Set.of(
            "POST /api/checkout", "oteldemo.CheckoutService/PlaceOrder", "oteldemo.CartService/GetCart",
            "oteldemo.CartService/EmptyCart", "POST /oteldemo.CartService/GetCart",
            "POST /oteldemo.CartService/EmptyCart", "oteldemo.ProductCatalogService/GetProduct",
            "oteldemo.CurrencyService/Convert", "oteldemo.PaymentService/Charge", "charge",
            "POST /get-quote", "POST /ship-order", "POST /getquote", "POST /send_order_confirmation",
            "publish orders", "prepareOrderItemsAndShippingQuoteFromCart", "POST");

    Trace fetch(CheckoutTraffic.Order order) throws IOException, InterruptedException {
        if (!order.traceId().matches("[0-9a-f]{32}")) throw new IOException("Invalid trace ID");
        var response = send(request(ENDPOINT + order.traceId()));
        if (response.statusCode() == 404) {
            return new Trace(order.traceId(), order.requestMs(), order.destination(), List.of());
        }
        if (response.statusCode() != 200) throw new IOException("Jaeger HTTP " + response.statusCode());
        return parse(order, response.body());
    }

    // Jaeger v3 can return multiple JSON envelopes for one trace.
    static Trace parse(CheckoutTraffic.Order order, String body) throws IOException {
        Map<String, Span> spans = new LinkedHashMap<>();
        try (var stream = JSON.readerFor(JsonNode.class).<JsonNode>readValues(body)) {
            while (stream.hasNextValue()) {
                var envelope = stream.nextValue();
                if (envelope.has("error")) throw new IOException("Jaeger query error");
                for (var resource : envelope.required("result").required("resourceSpans")) {
                    String service = attribute(resource.path("resource"), "service.name")
                            .path("stringValue").asText();
                    if (!SERVICES.contains(service)) continue;
                    for (var scope : resource.path("scopeSpans")) {
                        for (var span : scope.path("spans")) {
                            if (!order.traceId().equals(span.path("traceId").asText())) continue;
                            if (!OPERATIONS.contains(span.path("name").asText())) continue;
                            Span sanitized = sanitize(service, span);
                            spans.putIfAbsent(sanitized.spanId(), sanitized);
                        }
                    }
                }
            }
        }
        return new Trace(order.traceId(), order.requestMs(), order.destination(),
                spans.values().stream().sorted(Comparator.comparingLong(Span::startNs)).toList());
    }

    private static Span sanitize(String service, JsonNode span) throws IOException {
        long start = span.required("startTimeUnixNano").asLong();
        long end = span.required("endTimeUnixNano").asLong();
        String id = span.required("spanId").asText();
        String parent = span.path("parentSpanId").asText("");
        if (end < start || start <= 0 || !id.matches("[0-9a-f]{16}") ||
                !(parent.isEmpty() || parent.matches("[0-9a-f]{16}"))) {
            throw new IOException("Invalid span timing or identity");
        }
        int grpc = attribute(span, "rpc.grpc.status_code").path("intValue").asInt(0);
        String code = grpc > 0 && grpc <= 16 ? "GRPC_" + grpc : null;
        return new Span(id, parent, service, span.required("name").asText(),
                KINDS.get(span.path("kind").asInt()), start, end - start,
                STATUS.get(span.path("status").path("code").asInt()), code);
    }

    private static JsonNode attribute(JsonNode source, String key) {
        for (var attribute : source.path("attributes")) {
            if (key.equals(attribute.path("key").asText())) return attribute.path("value");
        }
        return JSON.nullNode();
    }
}
