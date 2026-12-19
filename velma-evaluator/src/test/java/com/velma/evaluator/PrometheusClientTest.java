package com.velma.evaluator;

import com.velma.core.Snapshot.Sample;
import com.velma.core.Snapshot.Series;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class PrometheusClientTest {
    @Test
    void recoveryRequiresPositiveMembershipAndAnActualZeroLagReading() {
        var labels = Map.of("group", "accounting");
        var member = new Series("kafka_consumer_group_members", "members", labels, List.of(new Sample(1, 1)));
        var lag = new Series("kafka_consumer_group_lag_sum_ratio", "records", labels, List.of(new Sample(1, 0)));
        assertFalse(PrometheusClient.drained(List.of(member), "accounting"));
        assertFalse(PrometheusClient.drained(List.of(lag), "accounting"));
        assertFalse(PrometheusClient.drained(List.of(member, lag), "fraud-detection"));
        assertTrue(PrometheusClient.drained(List.of(member, lag), "accounting"));
    }

    @Test
    void preservesRealZeroAndOmitsUnavailableSamplesAndHostIdentifiers() throws Exception {
        var matrix = DemoHttp.JSON.readTree("""
                {"status":"success","data":{"resultType":"matrix","result":[{
                  "metric":{"__name__":"kafka_consumer_group_members","group":"accounting","host_name":"private"},
                  "values":[[100.123,"0"],[110,"NaN"],[120,"+Inf"]]
                }]}}
                """);
        var series = PrometheusClient.parse(matrix).getFirst();
        assertEquals(1, series.samples().size());
        assertEquals(100123, series.samples().getFirst().timestampMs());
        assertEquals(0, series.samples().getFirst().value());
        assertEquals("accounting", series.labels().get("group"));
        assertFalse(series.labels().containsKey("host_name"));
    }
}
