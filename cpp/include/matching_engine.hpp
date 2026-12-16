#pragma once

#include <cstdint>
#include <deque>
#include <map>
#include <optional>
#include <string>
#include <unordered_map>
#include <vector>

namespace exchange {

enum class Side { Buy, Sell };
enum class OrderType { Limit, Market };

struct Order {
    std::uint64_t id = 0;          // 0 = let the engine assign one
    std::string symbol;
    Side side = Side::Buy;
    OrderType type = OrderType::Limit;
    std::int64_t price_cents = 0;  // ignored for market orders; integer cents avoids float drift
    std::int64_t quantity = 0;     // remaining quantity while resting
    std::uint64_t sequence = 0;    // arrival order, assigned by the engine (time priority)
    std::string owner;             // optional; same-owner resting orders are skipped (self-trade prevention)
};

struct Trade {
    std::uint64_t buy_order_id = 0;
    std::uint64_t sell_order_id = 0;
    std::string symbol;
    std::int64_t price_cents = 0;  // resting order's price
    std::int64_t quantity = 0;
    std::uint64_t sequence = 0;
};

struct Level {
    std::int64_t price_cents = 0;
    std::int64_t total_quantity = 0;
    std::size_t order_count = 0;
};

struct SubmitResult {
    bool accepted = false;
    std::uint64_t order_id = 0;
    std::int64_t filled_quantity = 0;
    std::int64_t remaining_quantity = 0;  // resting (limit) or cancelled remainder (market)
    bool resting = false;
    std::vector<Trade> trades;
    std::string error;
};

// Price-time priority matching engine, one order book per symbol.
//
// Rules:
//  - Better price matches first; at the same price, earlier arrival matches first (FIFO).
//  - A trade executes at the resting order's price.
//  - Limit orders rest if not fully filled; market orders never rest
//    (any unfilled remainder is cancelled).
//  - Partial fills are supported on both sides.
//  - Self-trade prevention: a non-empty owner never matches its own resting orders.
class MatchingEngine {
public:
    SubmitResult submit(Order order);
    bool cancel(std::uint64_t order_id);
    std::optional<Order> find_order(std::uint64_t order_id) const;

    std::optional<std::int64_t> best_bid(const std::string& symbol) const;
    std::optional<std::int64_t> best_ask(const std::string& symbol) const;
    std::vector<Level> bid_levels(const std::string& symbol) const;  // best first
    std::vector<Level> ask_levels(const std::string& symbol) const;  // best first
    std::vector<std::string> symbols() const;
    const std::vector<Trade>& trades() const { return trades_; }

private:
    struct Book {
        std::map<std::int64_t, std::deque<Order>, std::greater<std::int64_t>> bids;
        std::map<std::int64_t, std::deque<Order>> asks;
    };

    std::unordered_map<std::string, Book> books_;
    std::vector<Trade> trades_;
    std::uint64_t next_order_id_ = 1;
    std::uint64_t next_sequence_ = 1;
};

std::string format_price(std::int64_t price_cents);  // e.g. 15025 -> "150.25"
const char* to_string(Side side);
const char* to_string(OrderType type);

}  // namespace exchange
