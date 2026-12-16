package com.keshav.stockexchange;

import com.keshav.stockexchange.model.Enums.OrderStatus;
import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.OrderEntity;
import com.keshav.stockexchange.model.Stock;
import com.keshav.stockexchange.model.Trade;
import com.keshav.stockexchange.repo.OrderRepository;
import com.keshav.stockexchange.repo.StockRepository;
import com.keshav.stockexchange.repo.TradeRepository;
import com.keshav.stockexchange.service.ExchangeService;
import com.keshav.stockexchange.service.ExchangeService.OrderRejectedException;
import com.keshav.stockexchange.service.ExchangeService.Portfolio;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Seeded book for ACME (reference 100.00): bids 99.50x100, 99.00x150, ...;
 * asks 100.50x100, 101.00x150, ... Demo account starts with 100,000.00 cash
 * and 50 ACME. Each test runs in a transaction that is rolled back.
 */
@SpringBootTest
@Transactional
class ExchangeServiceTest {

    @Autowired
    ExchangeService exchange;
    @Autowired
    OrderRepository orders;
    @Autowired
    TradeRepository trades;
    @Autowired
    StockRepository stocks;

    private static void assertMoney(String expected, BigDecimal actual) {
        assertEquals(0, new BigDecimal(expected).compareTo(actual),
                () -> "expected " + expected + " but was " + actual);
    }

    @Test
    void limitBuyCrossingBookFillsAtRestingPriceWithPriceImprovement() {
        // Limit 101.00 but best ask is 100.50: must execute at 100.50.
        OrderEntity order = exchange.placeOrder("ACME", Side.BUY, OrderType.LIMIT,
                10, new BigDecimal("101.00"));

        assertEquals(OrderStatus.FILLED, order.getStatus());
        assertEquals(10, order.getFilledQuantity());
        List<Trade> executed = trades.findBySymbol("ACME");
        assertEquals(1, executed.size());
        assertMoney("100.50", executed.get(0).getPrice());

        Portfolio portfolio = exchange.portfolio();
        // Paid 10 * 100.50 = 1005.00; nothing left reserved.
        assertMoney("98995.00", portfolio.cashAvailable);
        assertMoney("0.00", portfolio.cashReserved);
        // 50 seeded + 10 bought.
        assertEquals(60, portfolio.holdings.get(0).quantityTotal);
    }

    @Test
    void marketSellExecutesAgainstBestBid() {
        OrderEntity order = exchange.placeOrder("ACME", Side.SELL, OrderType.MARKET, 10, null);

        assertEquals(OrderStatus.FILLED, order.getStatus());
        List<Trade> executed = trades.findBySymbol("ACME");
        assertEquals(1, executed.size());
        assertMoney("99.50", executed.get(0).getPrice());
        Portfolio portfolio = exchange.portfolio();
        assertMoney("100995.00", portfolio.cashAvailable); // +10 * 99.50
        assertEquals(40, portfolio.holdings.get(0).quantityTotal);
    }

    @Test
    void priceTimePriorityOldestOrderAtBestPriceFillsFirst() {
        // Fresh symbol with two asks at the same price: the older must fill first.
        stocks.save(new Stock("TEST", "Test Co", new BigDecimal("10.00")));
        OrderEntity older = orders.save(new OrderEntity(ExchangeService.MARKET_MAKER,
                "TEST", Side.SELL, OrderType.LIMIT, new BigDecimal("10.00"), 5));
        OrderEntity newer = orders.save(new OrderEntity(ExchangeService.MARKET_MAKER,
                "TEST", Side.SELL, OrderType.LIMIT, new BigDecimal("10.00"), 5));
        // A cheaper ask placed later still wins on price.
        OrderEntity cheaper = orders.save(new OrderEntity(ExchangeService.MARKET_MAKER,
                "TEST", Side.SELL, OrderType.LIMIT, new BigDecimal("9.50"), 3));

        OrderEntity buy = exchange.placeOrder("TEST", Side.BUY, OrderType.LIMIT,
                10, new BigDecimal("10.00"));

        assertEquals(OrderStatus.FILLED, buy.getStatus());
        List<Trade> executed = trades.findBySymbol("TEST");
        assertEquals(3, executed.size());
        assertEquals(cheaper.getId(), executed.get(0).getSellOrderId());
        assertEquals(older.getId(), executed.get(1).getSellOrderId());
        assertEquals(newer.getId(), executed.get(2).getSellOrderId());
        assertEquals(3, executed.get(0).getQuantity());
        assertEquals(5, executed.get(1).getQuantity());
        assertEquals(2, executed.get(2).getQuantity());
    }

    @Test
    void partialFillRestsInBookAndCancelReleasesReservedCash() {
        // Only 100 shares at 100.50; limit 100.50 cannot take the 101.00 level.
        OrderEntity order = exchange.placeOrder("ACME", Side.BUY, OrderType.LIMIT,
                150, new BigDecimal("100.50"));
        assertEquals(OrderStatus.PARTIALLY_FILLED, order.getStatus());
        assertEquals(100, order.getFilledQuantity());
        assertEquals(50, order.remainingQuantity());

        Portfolio before = exchange.portfolio();
        // Reserved: 50 remaining * 100.50. Available: 100000 - 150*100.50.
        assertMoney("5025.00", before.cashReserved);
        assertMoney("84925.00", before.cashAvailable);

        OrderEntity cancelled = exchange.cancelOrder(order.getId());
        assertEquals(OrderStatus.CANCELLED, cancelled.getStatus());
        Portfolio after = exchange.portfolio();
        assertMoney("0.00", after.cashReserved);
        assertMoney("89950.00", after.cashAvailable); // only the 100 filled shares were paid for
    }

    @Test
    void restingLimitSellReservesSharesAndCancelReleasesThem() {
        // Ask 110.00 is above every bid, so the order rests.
        OrderEntity order = exchange.placeOrder("ACME", Side.SELL, OrderType.LIMIT,
                20, new BigDecimal("110.00"));
        assertEquals(OrderStatus.OPEN, order.getStatus());

        Portfolio before = exchange.portfolio();
        assertEquals(30, before.holdings.get(0).quantityAvailable);
        assertEquals(20, before.holdings.get(0).quantityReserved);

        exchange.cancelOrder(order.getId());
        Portfolio after = exchange.portfolio();
        assertEquals(50, after.holdings.get(0).quantityAvailable);
        assertEquals(0, after.holdings.get(0).quantityReserved);
    }

    @Test
    void marketOrderRemainderIsCancelledWhenBookIsThin() {
        stocks.save(new Stock("THIN", "Thin Co", new BigDecimal("10.00")));
        orders.save(new OrderEntity(ExchangeService.MARKET_MAKER, "THIN",
                Side.SELL, OrderType.LIMIT, new BigDecimal("10.00"), 4));

        OrderEntity buy = exchange.placeOrder("THIN", Side.BUY, OrderType.MARKET, 10, null);

        assertEquals(4, buy.getFilledQuantity());
        assertEquals(OrderStatus.CANCELLED, buy.getStatus());
        assertMoney("99960.00", exchange.portfolio().cashAvailable);
    }

    @Test
    void ownRestingOrderIsNotMatchedAgainstItself() {
        // Rest a sell at 99.00 (below best bid would cross the market maker,
        // so use a fresh symbol with no market-maker book instead).
        stocks.save(new Stock("SELF", "Self Co", new BigDecimal("10.00")));
        // Give the demo account shares via a market-maker ask first.
        orders.save(new OrderEntity(ExchangeService.MARKET_MAKER, "SELF",
                Side.SELL, OrderType.LIMIT, new BigDecimal("10.00"), 10));
        exchange.placeOrder("SELF", Side.BUY, OrderType.MARKET, 10, null);

        OrderEntity ownAsk = exchange.placeOrder("SELF", Side.SELL, OrderType.LIMIT,
                10, new BigDecimal("10.00"));
        assertEquals(OrderStatus.OPEN, ownAsk.getStatus());

        OrderEntity ownBid = exchange.placeOrder("SELF", Side.BUY, OrderType.LIMIT,
                10, new BigDecimal("10.00"));
        // Self-trade prevention: the bid rests instead of washing with the ask.
        assertEquals(OrderStatus.OPEN, ownBid.getStatus());
        assertEquals(0, ownBid.getFilledQuantity());
        assertEquals(1, trades.findBySymbol("SELF").size());
    }

    @Test
    void rejectsOrdersTheAccountCannotBack() {
        assertThrows(OrderRejectedException.class, () -> exchange.placeOrder(
                "ACME", Side.BUY, OrderType.LIMIT, 100000, new BigDecimal("100.00")));
        assertThrows(OrderRejectedException.class, () -> exchange.placeOrder(
                "ACME", Side.SELL, OrderType.LIMIT, 51, new BigDecimal("110.00")));
        assertThrows(OrderRejectedException.class, () -> exchange.placeOrder(
                "NOPE", Side.BUY, OrderType.MARKET, 1, null));
        assertThrows(OrderRejectedException.class, () -> exchange.placeOrder(
                "ACME", Side.BUY, OrderType.LIMIT, 0, new BigDecimal("100.00")));
        assertThrows(OrderRejectedException.class, () -> exchange.placeOrder(
                "ACME", Side.BUY, OrderType.LIMIT, 1, null));
    }

    @Test
    void cancellingAFilledOrderIsRejected() {
        OrderEntity filled = exchange.placeOrder("ACME", Side.BUY, OrderType.MARKET, 1, null);
        assertEquals(OrderStatus.FILLED, filled.getStatus());
        assertThrows(OrderRejectedException.class, () -> exchange.cancelOrder(filled.getId()));
        assertTrue(exchange.demoOrders().stream()
                .anyMatch(o -> o.getId().equals(filled.getId())));
    }
}
