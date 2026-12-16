package com.keshav.stockexchange;

import com.keshav.stockexchange.model.Enums.OrderStatus;
import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.OrderEntity;
import com.keshav.stockexchange.repo.TradeRepository;
import com.keshav.stockexchange.service.ExchangeService;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * End-to-end with matching delegated to the real C++ engine
 * (matching.engine=cpp). Skipped unless the binary is built:
 *   cmake -S ../cpp -B ../cpp/build && cmake --build ../cpp/build
 * One sequential test on purpose: engine state lives for the app run.
 */
@SpringBootTest(properties = "matching.engine=cpp")
@Transactional
class CppEngineModeTest {

    @Autowired
    ExchangeService exchange;
    @Autowired
    TradeRepository trades;

    @BeforeAll
    static void requireBinary() {
        Assumptions.assumeTrue(Files.isExecutable(Path.of("../cpp/build/stock_exchange")),
                "C++ engine not built; skipping cpp-mode test");
    }

    @Test
    void cppEngineMatchesAndJavaSettles() {
        // Seeded ACME ask is 100.50 x100; limit 101.00 fills at 100.50.
        OrderEntity buy = exchange.placeOrder("ACME", Side.BUY, OrderType.LIMIT,
                10, new BigDecimal("101.00"));
        assertEquals(OrderStatus.FILLED, buy.getStatus());
        assertEquals(1, trades.findBySymbol("ACME").size());
        assertEquals(0, new BigDecimal("100.50")
                .compareTo(trades.findBySymbol("ACME").get(0).getPrice()));

        // Non-crossing limit rests in both the database and the engine,
        // then cancels cleanly through both.
        OrderEntity resting = exchange.placeOrder("ACME", Side.BUY, OrderType.LIMIT,
                5, new BigDecimal("90.00"));
        assertEquals(OrderStatus.OPEN, resting.getStatus());
        assertEquals(OrderStatus.CANCELLED, exchange.cancelOrder(resting.getId()).getStatus());
    }
}
