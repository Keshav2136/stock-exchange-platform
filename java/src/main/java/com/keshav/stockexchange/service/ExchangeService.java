package com.keshav.stockexchange.service;

import com.keshav.stockexchange.engine.CppEngineClient.Ack;
import com.keshav.stockexchange.engine.CppEngineClient.EngineProtocolException;
import com.keshav.stockexchange.engine.CppEngineClient.EngineUnavailableException;
import com.keshav.stockexchange.engine.CppEngineClient.TradeLine;
import com.keshav.stockexchange.engine.EngineGateway;
import com.keshav.stockexchange.model.Account;
import com.keshav.stockexchange.model.Enums.OrderStatus;
import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.Holding;
import com.keshav.stockexchange.model.OrderEntity;
import com.keshav.stockexchange.model.Stock;
import com.keshav.stockexchange.model.Trade;
import com.keshav.stockexchange.repo.AccountRepository;
import com.keshav.stockexchange.repo.HoldingRepository;
import com.keshav.stockexchange.repo.OrderRepository;
import com.keshav.stockexchange.repo.StockRepository;
import com.keshav.stockexchange.repo.TradeRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The matching engine and account ledger for the simulation.
 *
 * Matching is price-time priority: an incoming order trades against the
 * best-priced resting order on the opposite side, oldest first at each
 * price, and executes at the resting order's price. Limit orders that do
 * not fully fill rest in the book; market orders are immediate-or-cancel
 * (any unfilled remainder is cancelled). The demo account's own resting
 * orders are skipped when matching (self-trade prevention).
 *
 * Cash and shares are reserved when a limit order is placed, so open
 * orders are always fully backed. All order placement/cancellation is
 * serialised on this service instance inside one transaction, which is
 * correct for this single-instance simulation; a multi-instance
 * deployment would need database locking or a dedicated matching process.
 *
 * Matching normally happens here in-process. With
 * matching.engine=cpp the matching decision is delegated to the C++
 * engine in ../../cpp over its line protocol (see EngineGateway); the
 * rules are the same and settlement still happens here.
 */
@Service
public class ExchangeService {

    public static final String DEMO_OWNER = "demo";
    public static final String MARKET_MAKER = "market-maker";
    public static final BigDecimal STARTING_CASH = new BigDecimal("100000.00");

    private static final List<OrderStatus> RESTING =
            List.of(OrderStatus.OPEN, OrderStatus.PARTIALLY_FILLED);

    private final StockRepository stocks;
    private final AccountRepository accounts;
    private final HoldingRepository holdings;
    private final OrderRepository orders;
    private final TradeRepository trades;
    private final EngineGateway engine;
    private final TransactionTemplate tx;

    public ExchangeService(StockRepository stocks, AccountRepository accounts,
                           HoldingRepository holdings, OrderRepository orders,
                           TradeRepository trades, EngineGateway engine,
                           PlatformTransactionManager txManager) {
        this.stocks = stocks;
        this.accounts = accounts;
        this.holdings = holdings;
        this.orders = orders;
        this.trades = trades;
        this.engine = engine;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Thrown for any order the account or the book cannot accept. */
    public static class OrderRejectedException extends RuntimeException {
        public OrderRejectedException(String message) {
            super(message);
        }
    }

    // ------------------------------------------------------------------
    // Order entry
    // ------------------------------------------------------------------

    public synchronized OrderEntity placeOrder(String symbol, Side side, OrderType type,
                                               long quantity, BigDecimal limitPrice) {
        return tx.execute(status -> doPlaceOrder(symbol, side, type, quantity, limitPrice));
    }

    private OrderEntity doPlaceOrder(String symbol, Side side, OrderType type,
                                     long quantity, BigDecimal limitPrice) {
        if (symbol == null || symbol.isBlank()) {
            throw new OrderRejectedException("Symbol is required.");
        }
        String sym = symbol.trim().toUpperCase();
        Stock stock = stocks.findById(sym)
                .orElseThrow(() -> new OrderRejectedException("Unknown symbol: " + sym));
        if (side == null || type == null) {
            throw new OrderRejectedException("Side and order type are required.");
        }
        if (quantity <= 0) {
            throw new OrderRejectedException("Quantity must be a positive whole number.");
        }
        BigDecimal limit = null;
        if (type == OrderType.LIMIT) {
            if (limitPrice == null || limitPrice.signum() <= 0) {
                throw new OrderRejectedException("A limit order needs a positive limit price.");
            }
            limit = limitPrice.setScale(2, RoundingMode.HALF_UP);
        }

        Account account = demoAccount();
        Holding holding = holdingFor(sym);

        // Reserve the backing for the order before it can trade or rest.
        if (side == Side.BUY && type == OrderType.LIMIT) {
            BigDecimal cost = limit.multiply(BigDecimal.valueOf(quantity));
            if (account.getCashAvailable().compareTo(cost) < 0) {
                throw new OrderRejectedException("Insufficient cash: this order needs "
                        + money(cost) + " reserved but only " + money(account.getCashAvailable())
                        + " is available.");
            }
            account.setCashAvailable(account.getCashAvailable().subtract(cost));
            account.setCashReserved(account.getCashReserved().add(cost));
        }
        if (side == Side.SELL) {
            if (holding.getQuantityAvailable() < quantity) {
                throw new OrderRejectedException("Insufficient shares: you hold "
                        + holding.getQuantityAvailable() + " available " + sym
                        + " but tried to sell " + quantity + ".");
            }
            if (type == OrderType.LIMIT) {
                holding.setQuantityAvailable(holding.getQuantityAvailable() - quantity);
                holding.setQuantityReserved(holding.getQuantityReserved() + quantity);
            }
        }
        if (side == Side.BUY && type == OrderType.MARKET
                && account.getCashAvailable().signum() <= 0) {
            throw new OrderRejectedException("Insufficient cash for a market buy.");
        }

        OrderEntity order = orders.save(
                new OrderEntity(DEMO_OWNER, sym, side, type, limit, quantity));
        match(order, stock, account, holding);

        if (order.remainingQuantity() > 0 && type == OrderType.MARKET) {
            // Immediate-or-cancel: a market order never rests in the book.
            order.markCancelled();
        }
        accounts.save(account);
        holdings.save(holding);
        return orders.save(order);
    }

    public synchronized OrderEntity cancelOrder(Long orderId) {
        return tx.execute(status -> doCancelOrder(orderId));
    }

    private OrderEntity doCancelOrder(Long orderId) {
        OrderEntity order = orders.findById(orderId)
                .filter(o -> DEMO_OWNER.equals(o.getOwner()))
                .orElseThrow(() -> new OrderRejectedException("Order not found: " + orderId));
        if (!order.getStatus().isResting()) {
            throw new OrderRejectedException("Order " + orderId + " is " + order.getStatus()
                    + " and cannot be cancelled.");
        }
        long remaining = order.remainingQuantity();
        Account account = demoAccount();
        Holding holding = holdingFor(order.getSymbol());
        if (order.getSide() == Side.BUY) {
            BigDecimal release = order.getLimitPrice().multiply(BigDecimal.valueOf(remaining));
            account.setCashReserved(account.getCashReserved().subtract(release));
            account.setCashAvailable(account.getCashAvailable().add(release));
        } else {
            holding.setQuantityReserved(holding.getQuantityReserved() - remaining);
            holding.setQuantityAvailable(holding.getQuantityAvailable() + remaining);
        }
        order.markCancelled();
        accounts.save(account);
        holdings.save(holding);
        OrderEntity saved = orders.save(order);
        engine.cancelQuietly(saved.getId());
        return saved;
    }

    // ------------------------------------------------------------------
    // Matching
    // ------------------------------------------------------------------

    private void match(OrderEntity incoming, Stock stock, Account account, Holding holding) {
        // The incoming order is already saved as OPEN; exclude it from the
        // book replay so it is only submitted once, as the aggressor.
        List<OrderEntity> restingBook = orders
                .findByStatusInOrderByCreatedAtAscIdAsc(RESTING).stream()
                .filter(o -> !o.getId().equals(incoming.getId()))
                .toList();
        if (engine.enabled()) {
            try {
                engine.ensureSynced(restingBook);
            } catch (EngineUnavailableException e) {
                // Fail closed: rejecting rolls back the reservation and
                // the order row, so nothing is left half-placed.
                throw new OrderRejectedException("C++ matching engine unavailable ("
                        + e.getMessage() + "); order rejected, nothing was traded.");
            }
            try {
                matchViaCppEngine(incoming, stock, account, holding);
            } catch (EngineProtocolException | EngineUnavailableException e) {
                throw new OrderRejectedException("C++ matching engine failed ("
                        + e.getMessage() + "); order rejected. Restart the app "
                        + "before placing more orders in cpp mode.");
            }
            return;
        }
        matchInProcess(incoming, stock, account, holding);
    }

    /**
     * Delegate the matching decision to the C++ engine and settle the
     * trades it reports. Reservations/settlement/persistence stay here.
     */
    private void matchViaCppEngine(OrderEntity incoming, Stock stock, Account account,
                                   Holding holding) {
        long quantity = incoming.remainingQuantity();
        if (incoming.getSide() == Side.BUY && incoming.getType() == OrderType.MARKET) {
            // The engine does not know the account balance, so cap a market
            // buy at what the cash can actually pay for, walking the ask
            // levels. The unfilled remainder is cancelled as usual.
            quantity = Math.min(quantity, affordableQuantity(incoming, account));
            if (quantity <= 0) {
                return;
            }
        }
        Ack ack = engine.submit(incoming, quantity);
        for (TradeLine line : ack.trades()) {
            long restingEngineId = incoming.getSide() == Side.BUY
                    ? line.sellEngineId() : line.buyEngineId();
            Long restingDbId = engine.dbIdForEngineId(restingEngineId);
            if (restingDbId == null) {
                throw new IllegalStateException(
                        "Engine trade references unknown resting order " + restingEngineId);
            }
            OrderEntity resting = orders.findById(restingDbId).orElseThrow();
            BigDecimal price = BigDecimal.valueOf(line.priceCents(), 2);
            settle(incoming, price, line.quantity(), account, holding);
            incoming.applyFill(line.quantity());
            resting.applyFill(line.quantity());
            orders.save(resting);
            stock.setLastPrice(price);
            stocks.save(stock);
            Long buyId = incoming.getSide() == Side.BUY ? incoming.getId() : resting.getId();
            Long sellId = incoming.getSide() == Side.SELL ? incoming.getId() : resting.getId();
            trades.save(new Trade(incoming.getSymbol(), price, line.quantity(), buyId, sellId));
        }
    }

    /** Shares a market buy can pay for at current ask levels (own asks skipped). */
    private long affordableQuantity(OrderEntity incoming, Account account) {
        BigDecimal cash = account.getCashAvailable();
        long affordable = 0;
        for (OrderEntity ask : orders
                .findBySymbolAndSideAndStatusInOrderByLimitPriceAscCreatedAtAscIdAsc(
                        incoming.getSymbol(), Side.SELL, RESTING)) {
            if (DEMO_OWNER.equals(ask.getOwner())) {
                continue;
            }
            long take = Math.min(ask.remainingQuantity(),
                    cash.divide(ask.getLimitPrice(), 0, RoundingMode.FLOOR).longValue());
            affordable += take;
            cash = cash.subtract(ask.getLimitPrice().multiply(BigDecimal.valueOf(take)));
            if (take < ask.remainingQuantity()) {
                break;
            }
        }
        return affordable;
    }

    private void matchInProcess(OrderEntity incoming, Stock stock, Account account,
                                Holding holding) {
        while (incoming.remainingQuantity() > 0) {
            List<OrderEntity> book = incoming.getSide() == Side.BUY
                    ? orders.findBySymbolAndSideAndStatusInOrderByLimitPriceAscCreatedAtAscIdAsc(
                            incoming.getSymbol(), Side.SELL, RESTING)
                    : orders.findBySymbolAndSideAndStatusInOrderByLimitPriceDescCreatedAtAscIdAsc(
                            incoming.getSymbol(), Side.BUY, RESTING);

            OrderEntity resting = null;
            for (OrderEntity candidate : book) {
                if (DEMO_OWNER.equals(candidate.getOwner())) {
                    continue; // self-trade prevention
                }
                if (crosses(incoming, candidate)) {
                    resting = candidate;
                }
                break; // only the best-priced non-own order can trade next
            }
            if (resting == null) {
                return;
            }

            BigDecimal price = resting.getLimitPrice();
            long fill = Math.min(incoming.remainingQuantity(), resting.remainingQuantity());
            if (incoming.getSide() == Side.BUY && incoming.getType() == OrderType.MARKET) {
                long affordable = account.getCashAvailable()
                        .divide(price, 0, RoundingMode.FLOOR).longValue();
                if (affordable <= 0) {
                    return;
                }
                fill = Math.min(fill, affordable);
            }

            settle(incoming, price, fill, account, holding);
            incoming.applyFill(fill);
            resting.applyFill(fill);
            orders.save(resting);
            stock.setLastPrice(price);
            stocks.save(stock);
            Long buyId = incoming.getSide() == Side.BUY ? incoming.getId() : resting.getId();
            Long sellId = incoming.getSide() == Side.SELL ? incoming.getId() : resting.getId();
            trades.save(new Trade(incoming.getSymbol(), price, fill, buyId, sellId));
        }
    }

    private boolean crosses(OrderEntity incoming, OrderEntity resting) {
        if (incoming.getType() == OrderType.MARKET) {
            return true;
        }
        return incoming.getSide() == Side.BUY
                ? resting.getLimitPrice().compareTo(incoming.getLimitPrice()) <= 0
                : resting.getLimitPrice().compareTo(incoming.getLimitPrice()) >= 0;
    }

    /** Move cash/shares for one fill of the demo account's order. */
    private void settle(OrderEntity incoming, BigDecimal price, long fill,
                        Account account, Holding holding) {
        BigDecimal value = price.multiply(BigDecimal.valueOf(fill));
        if (incoming.getSide() == Side.BUY) {
            if (incoming.getType() == OrderType.LIMIT) {
                BigDecimal reservedForFill =
                        incoming.getLimitPrice().multiply(BigDecimal.valueOf(fill));
                account.setCashReserved(account.getCashReserved().subtract(reservedForFill));
                // Price improvement: refund the difference vs the limit.
                account.setCashAvailable(
                        account.getCashAvailable().add(reservedForFill.subtract(value)));
            } else {
                account.setCashAvailable(account.getCashAvailable().subtract(value));
            }
            long heldBefore = holding.getQuantityTotal();
            BigDecimal newAverage = holding.getAverageCost()
                    .multiply(BigDecimal.valueOf(heldBefore)).add(value)
                    .divide(BigDecimal.valueOf(heldBefore + fill), 4, RoundingMode.HALF_UP);
            holding.setAverageCost(newAverage);
            holding.setQuantityAvailable(holding.getQuantityAvailable() + fill);
        } else {
            if (incoming.getType() == OrderType.LIMIT) {
                holding.setQuantityReserved(holding.getQuantityReserved() - fill);
            } else {
                holding.setQuantityAvailable(holding.getQuantityAvailable() - fill);
            }
            account.setCashAvailable(account.getCashAvailable().add(value));
            if (holding.getQuantityTotal() == 0) {
                holding.setAverageCost(BigDecimal.ZERO);
            }
        }
    }

    // ------------------------------------------------------------------
    // Read models for the pages and API
    // ------------------------------------------------------------------

    public static class SymbolRow {
        public String symbol;
        public String name;
        public BigDecimal lastPrice;
        public BigDecimal referencePrice;
        public BigDecimal changePercent;
        public BigDecimal bestBid;
        public BigDecimal bestAsk;
        public BigDecimal spread;
        public long volume;
        public long tradeCount;
    }

    public List<SymbolRow> dashboardRows() {
        List<SymbolRow> rows = new ArrayList<>();
        for (Stock stock : stocks.findAll()) {
            SymbolRow row = new SymbolRow();
            row.symbol = stock.getSymbol();
            row.name = stock.getName();
            row.lastPrice = stock.getLastPrice();
            row.referencePrice = stock.getReferencePrice();
            row.changePercent = stock.getLastPrice().subtract(stock.getReferencePrice())
                    .multiply(BigDecimal.valueOf(100))
                    .divide(stock.getReferencePrice(), 2, RoundingMode.HALF_UP);
            List<Level> bids = book(stock.getSymbol()).bids;
            List<Level> asks = book(stock.getSymbol()).asks;
            row.bestBid = bids.isEmpty() ? null : bids.get(0).price;
            row.bestAsk = asks.isEmpty() ? null : asks.get(0).price;
            row.spread = (row.bestBid == null || row.bestAsk == null)
                    ? null : row.bestAsk.subtract(row.bestBid);
            List<Trade> symbolTrades = trades.findBySymbol(stock.getSymbol());
            row.volume = symbolTrades.stream().mapToLong(Trade::getQuantity).sum();
            row.tradeCount = symbolTrades.size();
            rows.add(row);
        }
        rows.sort((a, b) -> a.symbol.compareTo(b.symbol));
        return rows;
    }

    public static class Level {
        public BigDecimal price;
        public long quantity;
        public long orderCount;

        Level(BigDecimal price) {
            this.price = price;
        }
    }

    public static class Book {
        public String symbol;
        public List<Level> bids = new ArrayList<>();
        public List<Level> asks = new ArrayList<>();
    }

    /** Aggregated order book (price levels) for one symbol. */
    public Book book(String symbol) {
        String sym = symbol == null ? "" : symbol.trim().toUpperCase();
        if (!stocks.existsById(sym)) {
            throw new OrderRejectedException("Unknown symbol: " + sym);
        }
        Book book = new Book();
        book.symbol = sym;
        book.bids = aggregate(orders
                .findBySymbolAndSideAndStatusInOrderByLimitPriceDescCreatedAtAscIdAsc(
                        sym, Side.BUY, RESTING));
        book.asks = aggregate(orders
                .findBySymbolAndSideAndStatusInOrderByLimitPriceAscCreatedAtAscIdAsc(
                        sym, Side.SELL, RESTING));
        return book;
    }

    private List<Level> aggregate(List<OrderEntity> resting) {
        Map<BigDecimal, Level> byPrice = new LinkedHashMap<>();
        for (OrderEntity order : resting) {
            Level level = byPrice.computeIfAbsent(order.getLimitPrice(), Level::new);
            level.quantity += order.remainingQuantity();
            level.orderCount++;
        }
        return new ArrayList<>(byPrice.values());
    }

    public static class HoldingRow {
        public String symbol;
        public long quantityAvailable;
        public long quantityReserved;
        public long quantityTotal;
        public BigDecimal averageCost;
        public BigDecimal lastPrice;
        public BigDecimal marketValue;
        public BigDecimal unrealisedPnl;
    }

    public static class Portfolio {
        public BigDecimal cashAvailable;
        public BigDecimal cashReserved;
        public BigDecimal cashTotal;
        public BigDecimal holdingsValue;
        public BigDecimal totalEquity;
        public List<HoldingRow> holdings = new ArrayList<>();
    }

    public Portfolio portfolio() {
        Account account = demoAccount();
        Portfolio portfolio = new Portfolio();
        portfolio.cashAvailable = account.getCashAvailable();
        portfolio.cashReserved = account.getCashReserved();
        portfolio.cashTotal = account.getCashTotal();
        BigDecimal holdingsValue = BigDecimal.ZERO;
        for (Holding holding : holdings.findByOwnerOrderBySymbolAsc(DEMO_OWNER)) {
            if (holding.getQuantityTotal() == 0) {
                continue;
            }
            Stock stock = stocks.findById(holding.getSymbol()).orElseThrow();
            HoldingRow row = new HoldingRow();
            row.symbol = holding.getSymbol();
            row.quantityAvailable = holding.getQuantityAvailable();
            row.quantityReserved = holding.getQuantityReserved();
            row.quantityTotal = holding.getQuantityTotal();
            row.averageCost = holding.getAverageCost();
            row.lastPrice = stock.getLastPrice();
            row.marketValue = stock.getLastPrice()
                    .multiply(BigDecimal.valueOf(row.quantityTotal));
            row.unrealisedPnl = stock.getLastPrice().subtract(holding.getAverageCost())
                    .multiply(BigDecimal.valueOf(row.quantityTotal))
                    .setScale(2, RoundingMode.HALF_UP);
            holdingsValue = holdingsValue.add(row.marketValue);
            portfolio.holdings.add(row);
        }
        portfolio.holdingsValue = holdingsValue;
        portfolio.totalEquity = portfolio.cashTotal.add(holdingsValue);
        return portfolio;
    }

    public List<Stock> listStocks() {
        List<Stock> all = stocks.findAll();
        all.sort((a, b) -> a.getSymbol().compareTo(b.getSymbol()));
        return all;
    }

    public List<OrderEntity> demoOrders() {
        return orders.findByOwnerOrderByCreatedAtDescIdDesc(DEMO_OWNER);
    }

    public long openOrderCount() {
        return orders.countByOwnerAndStatusIn(DEMO_OWNER, RESTING);
    }

    public List<Trade> recentTrades() {
        return trades.findTop50ByOrderByCreatedAtDescIdDesc();
    }

    public List<Trade> recentTrades(String symbol) {
        return trades.findTop50BySymbolOrderByCreatedAtDescIdDesc(
                symbol.trim().toUpperCase());
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    public Account demoAccount() {
        return accounts.findByOwner(DEMO_OWNER)
                .orElseGet(() -> accounts.save(new Account(DEMO_OWNER, STARTING_CASH)));
    }

    private Holding holdingFor(String symbol) {
        return holdings.findByOwnerAndSymbol(DEMO_OWNER, symbol)
                .orElseGet(() -> holdings.save(new Holding(DEMO_OWNER, symbol)));
    }

    static String money(BigDecimal amount) {
        return amount.setScale(2, RoundingMode.HALF_UP).toPlainString();
    }
}
