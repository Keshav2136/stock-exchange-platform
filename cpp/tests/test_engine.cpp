#include "matching_engine.hpp"

#include <iostream>
#include <string>

using namespace exchange;

namespace {
int failures = 0;
int checks = 0;

void check(bool condition, const std::string& name) {
    ++checks;
    if (!condition) {
        ++failures;
        std::cout << "FAIL: " << name << '\n';
    }
}

Order order(const std::string& symbol, Side side, OrderType type,
            std::int64_t price_cents, std::int64_t qty) {
    Order o;
    o.symbol = symbol;
    o.side = side;
    o.type = type;
    o.price_cents = price_cents;
    o.quantity = qty;
    return o;
}
Order limit(const std::string& s, Side side, std::int64_t price, std::int64_t qty) {
    return order(s, side, OrderType::Limit, price, qty);
}
Order market(const std::string& s, Side side, std::int64_t qty) {
    return order(s, side, OrderType::Market, 0, qty);
}
}  // namespace

int main() {
    // 1. Non-crossing limit orders rest; best bid/ask reflect them.
    {
        MatchingEngine e;
        auto buy = e.submit(limit("ACME", Side::Buy, 9900, 10));
        auto sell = e.submit(limit("ACME", Side::Sell, 10100, 10));
        check(buy.accepted && buy.resting && buy.filled_quantity == 0, "buy rests");
        check(sell.accepted && sell.resting, "sell rests");
        check(e.trades().empty(), "no trade when not crossing");
        check(e.best_bid("ACME") == 9900, "best bid");
        check(e.best_ask("ACME") == 10100, "best ask");
    }

    // 2. Crossing limit buy executes at the resting price, partial fill rests.
    {
        MatchingEngine e;
        e.submit(limit("ACME", Side::Sell, 10000, 30));
        auto buy = e.submit(limit("ACME", Side::Buy, 10500, 50));
        check(buy.trades.size() == 1, "one trade on cross");
        check(buy.trades[0].price_cents == 10000, "trade at resting price");
        check(buy.trades[0].quantity == 30, "trade quantity");
        check(buy.filled_quantity == 30 && buy.remaining_quantity == 20, "partial fill amounts");
        check(buy.resting, "limit remainder rests");
        check(e.best_bid("ACME") == 10500, "remainder is best bid");
        check(!e.best_ask("ACME").has_value(), "ask side empty");
    }

    // 3. Price priority: cheaper ask fills before a dearer earlier ask.
    {
        MatchingEngine e;
        auto dear = e.submit(limit("ACME", Side::Sell, 10200, 10));
        auto cheap = e.submit(limit("ACME", Side::Sell, 10100, 10));
        auto buy = e.submit(limit("ACME", Side::Buy, 10200, 15));
        check(buy.trades.size() == 2, "sweeps both levels");
        check(buy.trades[0].sell_order_id == cheap.order_id, "better price first");
        check(buy.trades[1].sell_order_id == dear.order_id, "worse price second");
        check(buy.trades[1].quantity == 5, "partial at second level");
    }

    // 4. Time priority: same price fills FIFO.
    {
        MatchingEngine e;
        auto first = e.submit(limit("ACME", Side::Sell, 10000, 10));
        auto second = e.submit(limit("ACME", Side::Sell, 10000, 10));
        auto buy = e.submit(limit("ACME", Side::Buy, 10000, 15));
        check(buy.trades.size() == 2, "fifo two trades");
        check(buy.trades[0].sell_order_id == first.order_id, "earlier order first");
        check(buy.trades[1].sell_order_id == second.order_id, "later order second");
        auto resting = e.find_order(second.order_id);
        check(resting.has_value() && resting->quantity == 5, "second partially resting");
    }

    // 5. Market order sweeps levels; unfilled remainder is cancelled, never rests.
    {
        MatchingEngine e;
        e.submit(limit("ACME", Side::Sell, 10000, 10));
        e.submit(limit("ACME", Side::Sell, 10100, 10));
        auto buy = e.submit(market("ACME", Side::Buy, 25));
        check(buy.filled_quantity == 20, "market fills available liquidity");
        check(buy.remaining_quantity == 5, "market remainder reported");
        check(!buy.resting, "market never rests");
        check(!e.best_bid("ACME").has_value(), "no bid left by market order");
    }

    // 6. Market sell into bids, best bid first.
    {
        MatchingEngine e;
        e.submit(limit("ACME", Side::Buy, 9900, 10));
        auto best = e.submit(limit("ACME", Side::Buy, 10000, 10));
        auto sell = e.submit(market("ACME", Side::Sell, 10));
        check(sell.trades.size() == 1 && sell.trades[0].buy_order_id == best.order_id,
              "market sell hits best bid");
        check(sell.trades[0].price_cents == 10000, "market sell at bid price");
    }

    // 7. Cancel removes a resting order; filled/unknown ids cannot be cancelled.
    {
        MatchingEngine e;
        auto buy = e.submit(limit("ACME", Side::Buy, 9900, 10));
        check(e.cancel(buy.order_id), "cancel resting order");
        check(!e.best_bid("ACME").has_value(), "book empty after cancel");
        check(!e.cancel(buy.order_id), "double cancel fails");
        check(!e.cancel(99999), "cancel unknown id fails");
        e.submit(limit("ACME", Side::Sell, 10000, 5));
        auto filled = e.submit(limit("ACME", Side::Buy, 10000, 5));
        check(!e.cancel(filled.order_id), "cancel fully filled order fails");
    }

    // 8. Symbols have independent books.
    {
        MatchingEngine e;
        e.submit(limit("ACME", Side::Sell, 10000, 10));
        auto other = e.submit(limit("XYZ", Side::Buy, 10000, 10));
        check(other.trades.empty() && other.resting, "no cross-symbol matching");
        check(e.symbols().size() == 2, "two symbols tracked");
        check(e.best_ask("XYZ") == std::nullopt, "XYZ has no ask");
    }

    // 9. Validation rejects bad orders without touching the book.
    {
        MatchingEngine e;
        check(!e.submit(limit("ACME", Side::Buy, 10000, 0)).accepted, "zero qty rejected");
        check(!e.submit(limit("ACME", Side::Buy, 0, 10)).accepted, "zero limit price rejected");
        check(!e.submit(limit("", Side::Buy, 10000, 10)).accepted, "empty symbol rejected");
        check(e.trades().empty() && !e.best_bid("ACME").has_value(), "book untouched by rejects");
    }

    // 10. Book depth aggregates quantities per price level, best first.
    {
        MatchingEngine e;
        e.submit(limit("ACME", Side::Buy, 9900, 10));
        e.submit(limit("ACME", Side::Buy, 9900, 5));
        e.submit(limit("ACME", Side::Buy, 9800, 7));
        auto levels = e.bid_levels("ACME");
        check(levels.size() == 2, "two bid levels");
        check(levels[0].price_cents == 9900 && levels[0].total_quantity == 15 &&
                  levels[0].order_count == 2,
              "level aggregation");
        check(levels[1].price_cents == 9800, "levels sorted best first");
    }

    // 11. Market order with no liquidity fills nothing and does not rest.
    {
        MatchingEngine e;
        auto buy = e.submit(market("ACME", Side::Buy, 10));
        check(buy.accepted && buy.filled_quantity == 0 && !buy.resting,
              "market with no liquidity");
    }

    // 12. Self-trade prevention: same owner is skipped, others still trade.
    {
        MatchingEngine e;
        Order own_ask = limit("ACME", Side::Sell, 10000, 10);
        own_ask.owner = "demo";
        e.submit(own_ask);
        Order mm_ask = limit("ACME", Side::Sell, 10100, 10);
        mm_ask.owner = "market-maker";
        e.submit(mm_ask);
        Order buy = market("ACME", Side::Buy, 15);
        buy.owner = "demo";
        auto r = e.submit(buy);
        check(r.trades.size() == 1 && r.trades[0].price_cents == 10100,
              "own ask skipped, next level trades");
        check(e.best_ask("ACME") == 10000, "own ask still resting");
    }

    std::cout << (failures == 0 ? "ALL TESTS PASSED" : "TESTS FAILED") << ": "
              << (checks - failures) << '/' << checks << " checks passed\n";
    return failures == 0 ? 0 : 1;
}
