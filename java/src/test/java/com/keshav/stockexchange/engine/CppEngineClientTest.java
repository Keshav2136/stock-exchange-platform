package com.keshav.stockexchange.engine;

import com.keshav.stockexchange.engine.CppEngineClient.Ack;
import com.keshav.stockexchange.engine.CppEngineClient.EngineUnavailableException;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CppEngineClientTest {

    @Test
    void parsesAckAndTrades() throws Exception {
        Ack ack = CppEngineClient.parseAck(new ObjectMapper().readTree(
                "{\"ok\":true,\"type\":\"ack\",\"client_id\":42,\"engine_id\":7,"
                        + "\"filled\":10,\"remaining\":5,\"resting\":true,\"trades\":[{"
                        + "\"symbol\":\"ACME\",\"price_cents\":10050,\"quantity\":10,"
                        + "\"buy_engine_id\":7,\"sell_engine_id\":3}]}"));
        assertEquals(42, ack.clientId());
        assertEquals(7, ack.engineId());
        assertEquals(10, ack.filled());
        assertEquals(5, ack.remaining());
        assertTrue(ack.resting());
        assertEquals(1, ack.trades().size());
        assertEquals(10050, ack.trades().get(0).priceCents());
        assertEquals(3, ack.trades().get(0).sellEngineId());
    }

    @Test
    void missingBinaryIsUnavailableNotProtocolError() {
        assertThrows(EngineUnavailableException.class,
                () -> new CppEngineClient(List.of("/nonexistent/stock_exchange", "--serve"),
                        1000));
    }

    @Test
    void gatewayFailsClosedWhenEngineCannotStart() {
        EngineGateway gateway = new EngineGateway("cpp",
                "/nonexistent/stock_exchange --serve", 1000);
        assertTrue(gateway.enabled());
        assertThrows(EngineUnavailableException.class,
                () -> gateway.ensureSynced(List.of()));
        assertThrows(EngineUnavailableException.class,
                () -> gateway.ensureSynced(List.of()),
                "broken gateway keeps rejecting until restart, no silent fallback");
    }

    @Test
    void javaModeIsTheDefaultAndNeedsNoEngine() {
        assertFalse(new EngineGateway("java", "anything", 1000).enabled());
    }

    /** Real cross-language check; runs when the C++ binary has been built. */
    @Test
    void talksToRealCppEngineWhenBuilt() {
        Path binary = Path.of("../cpp/build/stock_exchange");
        Assumptions.assumeTrue(Files.isExecutable(binary),
                "C++ engine not built; skipping live protocol test");
        try (CppEngineClient client = new CppEngineClient(
                List.of(binary.toString(), "--serve"), 5000)) {
            assertTrue(client.ping());
            Ack sell = client.submit(1, "market-maker", "ACME", "SELL", "LIMIT", 10050L, 30);
            assertTrue(sell.resting());
            Ack buy = client.submit(2, "demo", "ACME", "BUY", "MARKET", null, 10);
            assertEquals(10, buy.filled());
            assertEquals(10050, buy.trades().get(0).priceCents());
            assertEquals(20, client.book("ACME").path("asks").get(0)
                    .path("quantity").asLong());
            assertTrue(client.cancel(sell.engineId()));
            assertFalse(client.cancel(sell.engineId()));
        }
    }
}
