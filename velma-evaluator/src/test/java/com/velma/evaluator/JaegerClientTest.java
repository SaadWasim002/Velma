package com.velma.evaluator;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class JaegerClientTest {
    @Test
    void mergesStreamingChunksAndDropsFaultDetails() throws Exception {
        String id = "a".repeat(32);
        String data = """
                {"result":{"resourceSpans":[{
                   "resource":{"attributes":[{"key":"service.name","value":{"stringValue":"payment"}}]},
                   "scopeSpans":[{"spans":[
                     {"traceId":"%s","name":"paymentFailure"},
                     {"traceId":"%s","spanId":"1234567890123456","name":"oteldemo.PaymentService/Charge",
                      "startTimeUnixNano":"1797690648444272819","endTimeUnixNano":"1797690648444272829",
                      "kind":2,"status":{"code":2,"message":"paymentFailure"},
                      "attributes":[{"key":"user.id","value":{"stringValue":"secret"}},
                                    {"key":"rpc.grpc.status_code","value":{"intValue":"13"}}]}
                   ]}]
                }]}}
                """.formatted(id, id);
        var trace = JaegerClient.parse(new CheckoutTraffic.Order(id, 1, "US", 500), data + data);
        assertEquals(1, trace.spans().size());
        var span = trace.spans().getFirst();
        assertEquals(10, span.durationNs());
        assertEquals("GRPC_13", span.errorCode());
        assertEquals("ERROR", span.status());
        assertTrue(trace.hasServer("payment"));
        assertFalse(trace.toString().contains("paymentFailure"));
        assertFalse(trace.toString().contains("secret"));
    }
}
