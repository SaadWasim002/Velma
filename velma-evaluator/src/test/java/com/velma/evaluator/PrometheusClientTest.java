package com.velma.evaluator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PrometheusClientTest {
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
