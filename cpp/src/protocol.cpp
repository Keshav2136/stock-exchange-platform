#include "protocol.hpp"

#include <cstdint>
#include <optional>
#include <sstream>

namespace exchange {
namespace {

// Minimal JSON field extraction, enough for this protocol's flat request
// objects. Not a general JSON parser: keys are looked up by name and
// values are read as a string or an integer.
std::optional<std::string> json_string(const std::string& json, const std::string& key) {
    const std::string needle = "\"" + key + "\"";
    std::size_t pos = json.find(needle);
    if (pos == std::string::npos) return std::nullopt;
    pos = json.find(':', pos + needle.size());
    if (pos == std::string::npos) return std::nullopt;
    ++pos;
    while (pos < json.size() && json[pos] == ' ') ++pos;
    if (pos >= json.size() || json[pos] != '"') return std::nullopt;
    std::string value;
    for (++pos; pos < json.size() && json[pos] != '"'; ++pos) {
        if (json[pos] == '\\' && pos + 1 < json.size()) ++pos;
        value += json[pos];
    }
    return value;
}

std::optional<std::int64_t> json_int(const std::string& json, const std::string& key) {
    const std::string needle = "\"" + key + "\"";
    std::size_t pos = json.find(needle);
    if (pos == std::string::npos) return std::nullopt;
    pos = json.find(':', pos + needle.size());
    if (pos == std::string::npos) return std::nullopt;
    ++pos;
    while (pos < json.size() && json[pos] == ' ') ++pos;
    try {
        std::size_t used = 0;
        const std::int64_t value = std::stoll(json.substr(pos), &used);
        if (used == 0) return std::nullopt;
        return value;
    } catch (...) {
        return std::nullopt;
    }
}

std::string json_escape(const std::string& text) {
    std::string out;
    for (char c : text) {
        if (c == '"' || c == '\\') out += '\\';
        out += c;
    }
    return out;
}

std::string error_reply(const std::string& message) {
    return "{\"ok\":false,\"error\":\"" + json_escape(message) + "\"}";
}

std::string levels_json(const std::vector<Level>& levels) {
    std::ostringstream out;
    out << '[';
    bool first = true;
    for (const Level& l : levels) {
        if (!first) out << ',';
        first = false;
        out << "{\"price_cents\":" << l.price_cents
            << ",\"quantity\":" << l.total_quantity
            << ",\"orders\":" << l.order_count << '}';
    }
    out << ']';
    return out.str();
}

}  // namespace

std::string handle_protocol_line(MatchingEngine& engine, const std::string& line) {
    const auto cmd = json_string(line, "cmd");
    if (!cmd) return error_reply("missing cmd");

    if (*cmd == "ping") return "{\"ok\":true,\"type\":\"pong\"}";
    if (*cmd == "quit") return "{\"ok\":true,\"type\":\"bye\"}";

    if (*cmd == "new") {
        const auto client_id = json_int(line, "client_id").value_or(0);
        const auto symbol = json_string(line, "symbol");
        const auto side = json_string(line, "side");
        const auto type = json_string(line, "type");
        const auto quantity = json_int(line, "quantity");
        auto reject = [&](const std::string& reason) {
            return "{\"ok\":false,\"type\":\"reject\",\"client_id\":" +
                   std::to_string(client_id) + ",\"error\":\"" + json_escape(reason) + "\"}";
        };
        if (!symbol || !side || !type || !quantity) return reject("missing order fields");

        Order order;
        order.owner = json_string(line, "owner").value_or("");
        order.symbol = *symbol;
        if (*side == "BUY") order.side = Side::Buy;
        else if (*side == "SELL") order.side = Side::Sell;
        else return reject("unknown side " + *side);
        if (*type == "LIMIT") {
            order.type = OrderType::Limit;
            const auto price = json_int(line, "price_cents");
            if (!price) return reject("limit order needs price_cents");
            order.price_cents = *price;
        } else if (*type == "MARKET") {
            order.type = OrderType::Market;
        } else {
            return reject("unknown type " + *type);
        }
        order.quantity = *quantity;

        const SubmitResult r = engine.submit(order);
        if (!r.accepted) return reject(r.error);
        std::ostringstream out;
        out << "{\"ok\":true,\"type\":\"ack\",\"client_id\":" << client_id
            << ",\"engine_id\":" << r.order_id
            << ",\"filled\":" << r.filled_quantity
            << ",\"remaining\":" << r.remaining_quantity
            << ",\"resting\":" << (r.resting ? "true" : "false") << ",\"trades\":[";
        bool first = true;
        for (const Trade& t : r.trades) {
            if (!first) out << ',';
            first = false;
            out << "{\"symbol\":\"" << json_escape(t.symbol)
                << "\",\"price_cents\":" << t.price_cents
                << ",\"quantity\":" << t.quantity
                << ",\"buy_engine_id\":" << t.buy_order_id
                << ",\"sell_engine_id\":" << t.sell_order_id << '}';
        }
        out << "]}";
        return out.str();
    }

    if (*cmd == "cancel") {
        const auto engine_id = json_int(line, "engine_id");
        if (!engine_id || *engine_id < 0) return error_reply("cancel needs engine_id");
        const bool removed = engine.cancel(static_cast<std::uint64_t>(*engine_id));
        return "{\"ok\":true,\"type\":\"cancelled\",\"engine_id\":" +
               std::to_string(*engine_id) + ",\"removed\":" + (removed ? "true" : "false") +
               "}";
    }

    if (*cmd == "book") {
        const auto symbol = json_string(line, "symbol");
        if (!symbol) return error_reply("book needs symbol");
        return "{\"ok\":true,\"type\":\"book\",\"symbol\":\"" + json_escape(*symbol) +
               "\",\"bids\":" + levels_json(engine.bid_levels(*symbol)) +
               ",\"asks\":" + levels_json(engine.ask_levels(*symbol)) + "}";
    }

    return error_reply("unknown cmd " + *cmd);
}

}  // namespace exchange
