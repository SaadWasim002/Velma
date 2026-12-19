package com.velma.evaluator;

import com.fasterxml.jackson.databind.JsonNode;
import com.velma.core.Snapshot.Sample;
import com.velma.core.Snapshot.Series;

import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import static com.velma.evaluator.DemoHttp.*;

final class PrometheusClient {
    private static final String ENDPOINT = "http://localhost:9090/api/v1/query";
    private static final String GROUPS = "group=~\"accounting|fraud-detection\"";
    private static final String CALLS = "traces_span_metrics_calls_total";
    private static final Map<String, String> UNITS = Map.of(
            CALLS, "calls",
            "kafka_consumer_group_members", "members",
            "kafka_consumer_group_lag_sum_ratio", "records",
            "kafka_consumer_group_offset_sum_ratio", "offset",
            "kafka_partition_current_offset_ratio", "offset");
    private static final Set<String> LABELS = Set.of("group", "topic", "partition",
            "service_name", "span_name", "status_code", "span_kind");
    private static final List<String> SELECTORS = List.of(
            CALLS + "{service_name=~\"payment|checkout\",span_kind=\"SPAN_KIND_SERVER\","
                    + "span_name=~\"oteldemo[.](PaymentService/Charge|CheckoutService/PlaceOrder)\"}",
            "kafka_consumer_group_members{" + GROUPS + "}",
            "{__name__=~\"kafka_consumer_group_(lag|offset)_sum_ratio\",topic=\"orders\"," + GROUPS + "}",
            "kafka_partition_current_offset_ratio{topic=\"orders\"}");

    List<Series> fetch(long startMs, long endMs) throws IOException, InterruptedException {
        List<Series> result = new ArrayList<>();
        // A range vector preserves scrape timestamps. A query_range step can repeat stale values.
        for (String selector : SELECTORS) {
            String expression = selector + "[" + (endMs - startMs) + "ms]";
            String url = ENDPOINT + "?query=" + URLEncoder.encode(expression, StandardCharsets.UTF_8)
                    + "&time=" + Instant.ofEpochMilli(endMs - 1);
            result.addAll(parse(JSON.readTree(requireOk(request(url)))));
        }
        return result;
    }

    static List<Series> parse(JsonNode response) throws IOException {
        if (!"success".equals(response.path("status").asText())
                || !"matrix".equals(response.at("/data/resultType").asText())) {
            throw new IOException("Expected a Prometheus range vector");
        }
        List<Series> result = new ArrayList<>();
        for (var row : response.required("data").required("result")) {
            var metric = row.required("metric");
            String name = metric.required("__name__").asText();
            if (!UNITS.containsKey(name)) continue;
            Map<String, String> labels = new TreeMap<>();
            for (String key : LABELS) {
                if (metric.has(key)) labels.put(key, metric.get(key).asText());
            }
            List<Sample> samples = new ArrayList<>();
            for (var pair : row.required("values")) {
                String value = pair.required(1).asText();
                if (Set.of("NaN", "+Inf", "-Inf").contains(value)) continue;
                long time = Math.round(pair.required(0).asDouble() * 1000);
                samples.add(new Sample(time, Double.parseDouble(value)));
            }
            result.add(new Series(name, UNITS.get(name), labels, samples));
        }
        return result;
    }

    boolean drainedSince(long recoveryMs) throws IOException, InterruptedException {
        long end = System.currentTimeMillis();
        var recent = fetch(Math.max(recoveryMs, end - 20_000), end);
        return drained(recent, "accounting") && drained(recent, "fraud-detection");
    }

    static boolean drained(List<Series> recent, String group) {
        boolean active = false;
        boolean caughtUp = false;
        for (Series series : recent) {
            if (!group.equals(series.labels().get("group")) || series.samples().isEmpty()) continue;
            double latest = series.samples().getLast().value();
            switch (series.metric()) {
                case "kafka_consumer_group_members" -> active = latest > 0;
                case "kafka_consumer_group_lag_sum_ratio" -> caughtUp = latest == 0;
            }
        }
        return active && caughtUp;
    }
}
