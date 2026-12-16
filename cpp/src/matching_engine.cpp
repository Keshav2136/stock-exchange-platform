#include "matching_engine.hpp"

#include <algorithm>
#include <cstdio>

namespace exchange {

namespace {
bool crosses(const Order& incoming, std::int64_t resting_price) {
    if (incoming.type == OrderType::Market) return true;
    return incoming.side == Side::Buy ? incoming.price_cents >= resting_price
                                      : incoming.price_cents <= resting_price;
}

template <typename Map>
std::vector<Level> levels_of(const Map& side) {
    std::vector<Level> out;
    for (const auto& [price, queue] : side) {
        Level level;
        level.price_cents = price;
        level.order_count = queue.size();
        for (const auto& order : queue) level.total_quantity += order.quantity;
        out.push_back(level);
    }
    return out;
}
}  // namespace

SubmitResult MatchingEngine::submit(Order order) {
    SubmitResult result;
    if (order.symbol.empty()) { result.error = "symbol must not be empty"; return result; }
    if (order.quantity <= 0) { result.error = "quantity must be positive"; return result; }
    if (order.type == OrderType::Limit && order.price_cents <= 0) {
        result.error = "limit price must be positive";
        return result;
    }
    if (order.id != 0 && find_order(order.id).has_value()) {
        result.error = "duplicate resting order id";
        return result;
    }
    if (order.id == 0) order.id = next_order_id_++;
    else next_order_id_ = std::max(next_order_id_, order.id + 1);
    order.sequence = next_sequence_++;

    result.accepted = true;
    result.order_id = order.id;
    const std::int64_t original_quantity = order.quantity;
    Book& book = books_[order.symbol];

    auto match_against = [&](auto& opposite) {
        // Best price first (map ordering); within a level, earliest arrival
        // first (FIFO). Own resting orders are skipped (self-trade
        // prevention), so scan levels in price order for the first
        // eligible counterparty.
        for (auto level_it = opposite.begin();
             level_it != opposite.end() && order.quantity > 0; ++level_it) {
            if (!crosses(order, level_it->first)) break;
            auto& queue = level_it->second;
            for (auto qit = queue.begin(); qit != queue.end() && order.quantity > 0;) {
                Order& resting = *qit;
                if (!order.owner.empty() && resting.owner == order.owner) {
                    ++qit;
                    continue;
                }
                const std::int64_t qty = std::min(order.quantity, resting.quantity);
                Trade trade;
                trade.buy_order_id = order.side == Side::Buy ? order.id : resting.id;
                trade.sell_order_id = order.side == Side::Sell ? order.id : resting.id;
                trade.symbol = order.symbol;
                trade.price_cents = resting.price_cents;
                trade.quantity = qty;
                trade.sequence = next_sequence_++;
                trades_.push_back(trade);
                result.trades.push_back(trade);
                order.quantity -= qty;
                resting.quantity -= qty;
                if (resting.quantity == 0) qit = queue.erase(qit);
                else ++qit;
            }
        }
        for (auto it = opposite.begin(); it != opposite.end();) {
            if (it->second.empty()) it = opposite.erase(it);
            else ++it;
        }
    };

    if (order.side == Side::Buy) match_against(book.asks);
    else match_against(book.bids);

    result.filled_quantity = original_quantity - order.quantity;
    result.remaining_quantity = order.quantity;

    if (order.quantity > 0 && order.type == OrderType::Limit) {
        if (order.side == Side::Buy) book.bids[order.price_cents].push_back(order);
        else book.asks[order.price_cents].push_back(order);
        result.resting = true;
    }
    // Market remainder is cancelled: it simply never rests.
    return result;
}

bool MatchingEngine::cancel(std::uint64_t order_id) {
    for (auto& [symbol, book] : books_) {
        (void)symbol;
        auto erase_from = [&](auto& side) {
            for (auto level_it = side.begin(); level_it != side.end(); ++level_it) {
                auto& queue = level_it->second;
                for (auto it = queue.begin(); it != queue.end(); ++it) {
                    if (it->id == order_id) {
                        queue.erase(it);
                        if (queue.empty()) side.erase(level_it);
                        return true;
                    }
                }
            }
            return false;
        };
        if (erase_from(book.bids) || erase_from(book.asks)) return true;
    }
    return false;
}

std::optional<Order> MatchingEngine::find_order(std::uint64_t order_id) const {
    for (const auto& [symbol, book] : books_) {
        (void)symbol;
        for (const auto& [price, queue] : book.bids)
            for (const auto& order : queue)
                if (order.id == order_id) return order;
        for (const auto& [price, queue] : book.asks)
            for (const auto& order : queue)
                if (order.id == order_id) return order;
    }
    return std::nullopt;
}

std::optional<std::int64_t> MatchingEngine::best_bid(const std::string& symbol) const {
    auto it = books_.find(symbol);
    if (it == books_.end() || it->second.bids.empty()) return std::nullopt;
    return it->second.bids.begin()->first;
}

std::optional<std::int64_t> MatchingEngine::best_ask(const std::string& symbol) const {
    auto it = books_.find(symbol);
    if (it == books_.end() || it->second.asks.empty()) return std::nullopt;
    return it->second.asks.begin()->first;
}

std::vector<Level> MatchingEngine::bid_levels(const std::string& symbol) const {
    auto it = books_.find(symbol);
    return it == books_.end() ? std::vector<Level>{} : levels_of(it->second.bids);
}

std::vector<Level> MatchingEngine::ask_levels(const std::string& symbol) const {
    auto it = books_.find(symbol);
    return it == books_.end() ? std::vector<Level>{} : levels_of(it->second.asks);
}

std::vector<std::string> MatchingEngine::symbols() const {
    std::vector<std::string> out;
    out.reserve(books_.size());
    for (const auto& [symbol, book] : books_) { (void)book; out.push_back(symbol); }
    std::sort(out.begin(), out.end());
    return out;
}

std::string format_price(std::int64_t price_cents) {
    char buffer[32];
    const bool negative = price_cents < 0;
    const std::int64_t abs_cents = negative ? -price_cents : price_cents;
    std::snprintf(buffer, sizeof(buffer), "%s%lld.%02lld", negative ? "-" : "",
                  static_cast<long long>(abs_cents / 100),
                  static_cast<long long>(abs_cents % 100));
    return buffer;
}

const char* to_string(Side side) { return side == Side::Buy ? "BUY" : "SELL"; }
const char* to_string(OrderType type) { return type == OrderType::Limit ? "LIMIT" : "MARKET"; }

}  // namespace exchange
