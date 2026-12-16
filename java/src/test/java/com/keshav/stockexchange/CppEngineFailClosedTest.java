package com.keshav.stockexchange;

import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.repo.TradeRepository;
import com.keshav.stockexchange.service.ExchangeService;
import com.keshav.stockexchange.service.ExchangeService.OrderRejectedException;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * cpp mode with an engine binary that does not exist: orders must be
 * rejected cleanly (fail closed), never silently matched in Java.
 */
@SpringBootTest(properties = {
        "matching.engine=cpp",
        "matching.engine.cpp-command=/nonexistent/stock_exchange --serve"})
@Transactional
class CppEngineFailClosedTest {

    @Autowired
    ExchangeService exchange;
    @Autowired
    TradeRepository trades;

    @Test
    void orderRejectedAndNothingTradesWhenEngineMissing() {
        OrderRejectedException e = assertThrows(OrderRejectedException.class,
                () -> exchange.placeOrder("ACME", Side.BUY, OrderType.LIMIT,
                        10, new BigDecimal("101.00")));
        assertTrue(e.getMessage().contains("rejected"));
        assertEquals(0, trades.findBySymbol("ACME").size());
        // The order row/reservation roll back with the service
        // transaction in a real run; this test's own transaction keeps
        // them visible until the test ends, so only the no-trade
        // outcome is asserted here.
    }
}
