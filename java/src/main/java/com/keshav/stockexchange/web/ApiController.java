package com.keshav.stockexchange.web;

import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.OrderEntity;
import com.keshav.stockexchange.model.Trade;
import com.keshav.stockexchange.service.ExchangeService;
import com.keshav.stockexchange.service.ExchangeService.Book;
import com.keshav.stockexchange.service.ExchangeService.OrderRejectedException;
import com.keshav.stockexchange.service.ExchangeService.Portfolio;
import com.keshav.stockexchange.service.ExchangeService.SymbolRow;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/** JSON API mirroring the web pages. */
@RestController
@RequestMapping("/api")
public class ApiController {

    private final ExchangeService exchange;

    public ApiController(ExchangeService exchange) {
        this.exchange = exchange;
    }

    public record PlaceOrderRequest(String symbol, Side side, OrderType type,
                                    Long quantity, BigDecimal limitPrice) {
    }

    public record OrderView(Long id, String symbol, Side side, OrderType type,
                            BigDecimal limitPrice, long quantity, long filledQuantity,
                            long remainingQuantity, String status, Instant createdAt) {
        static OrderView of(OrderEntity order) {
            return new OrderView(order.getId(), order.getSymbol(), order.getSide(),
                    order.getType(), order.getLimitPrice(), order.getQuantity(),
                    order.getFilledQuantity(), order.remainingQuantity(),
                    order.getStatus().name(), order.getCreatedAt());
        }
    }

    public record TradeView(Long id, String symbol, BigDecimal price, long quantity,
                            BigDecimal value, Long buyOrderId, Long sellOrderId,
                            Instant createdAt) {
        static TradeView of(Trade trade) {
            return new TradeView(trade.getId(), trade.getSymbol(), trade.getPrice(),
                    trade.getQuantity(), trade.getValue(), trade.getBuyOrderId(),
                    trade.getSellOrderId(), trade.getCreatedAt());
        }
    }

    @GetMapping("/health")
    public Map<String, String> health() {
        return Map.of("status", "ok", "mode", "simulation");
    }

    @GetMapping("/symbols")
    public List<SymbolRow> symbols() {
        return exchange.dashboardRows();
    }

    @GetMapping("/symbols/{symbol}/book")
    public Book book(@PathVariable String symbol) {
        return exchange.book(symbol);
    }

    @GetMapping("/orders")
    public List<OrderView> orders() {
        return exchange.demoOrders().stream().map(OrderView::of).toList();
    }

    @PostMapping("/orders")
    public ResponseEntity<OrderView> placeOrder(@RequestBody PlaceOrderRequest request) {
        if (request == null || request.quantity() == null) {
            throw new OrderRejectedException("Quantity is required.");
        }
        OrderEntity order = exchange.placeOrder(request.symbol(), request.side(),
                request.type(), request.quantity(), request.limitPrice());
        return ResponseEntity.status(HttpStatus.CREATED).body(OrderView.of(order));
    }

    @PostMapping("/orders/{id}/cancel")
    public OrderView cancelOrder(@PathVariable Long id) {
        return OrderView.of(exchange.cancelOrder(id));
    }

    @GetMapping("/trades")
    public List<TradeView> trades() {
        return exchange.recentTrades().stream().map(TradeView::of).toList();
    }

    @GetMapping("/portfolio")
    public Portfolio portfolio() {
        return exchange.portfolio();
    }

    @ExceptionHandler(OrderRejectedException.class)
    public ResponseEntity<Map<String, String>> rejected(OrderRejectedException e) {
        return ResponseEntity.badRequest().body(Map.of("error", e.getMessage()));
    }
}
