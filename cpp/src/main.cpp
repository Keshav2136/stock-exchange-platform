#include "matching_engine.hpp"
#include "protocol.hpp"

#include <cctype>
#include <cmath>
#include <iostream>
#include <sstream>
#include <string>

using namespace exchange;

namespace {

void print_trades(const std::vector<Trade>& trades) {
    for (const auto& t : trades) {
        std::cout << "  TRADE " << t.symbol << " qty=" << t.quantity
                  << " @ " << format_price(t.price_cents)
                  << " (buy #" << t.buy_order_id << ", sell #" << t.sell_order_id << ")\n";
    }
}

void print_result(const Order& order, const SubmitResult& r) {
    std::cout << to_string(order.side) << ' ' << order.symbol << ' ' << order.quantity
              << ' ' << to_string(order.type);
    if (order.type == OrderType::Limit) std::cout << " @ " << format_price(order.price_cents);
    if (!r.accepted) {
        std::cout << " -> REJECTED: " << r.error << '\n';
        return;
    }
    std::cout << " -> id #" << r.order_id << ", filled " << r.filled_quantity
              << ", remaining " << r.remaining_quantity
              << (r.resting ? " (resting)" : "") << '\n';
    print_trades(r.trades);
}

void print_book(const MatchingEngine& engine, const std::string& symbol) {
    std::cout << "Book " << symbol << ":\n  asks (best first):\n";
    for (const auto& l : engine.ask_levels(symbol))
        std::cout << "    " << format_price(l.price_cents) << " x " << l.total_quantity
                  << " (" << l.order_count << " orders)\n";
    std::cout << "  bids (best first):\n";
    for (const auto& l : engine.bid_levels(symbol))
        std::cout << "    " << format_price(l.price_cents) << " x " << l.total_quantity
                  << " (" << l.order_count << " orders)\n";
}

Order make_order(const std::string& symbol, Side side, OrderType type,
                 std::int64_t price_cents, std::int64_t qty) {
    Order o;
    o.symbol = symbol;
    o.side = side;
    o.type = type;
    o.price_cents = price_cents;
    o.quantity = qty;
    return o;
}

int run_demo() {
    MatchingEngine engine;
    std::cout << "=== Stock exchange matching engine demo (simulation) ===\n\n";

    auto submit = [&](const Order& o) { print_result(o, engine.submit(o)); };

    // Resting sell orders on ACME at three price levels.
    submit(make_order("ACME", Side::Sell, OrderType::Limit, 10100, 50));
    submit(make_order("ACME", Side::Sell, OrderType::Limit, 10050, 30));
    submit(make_order("ACME", Side::Sell, OrderType::Limit, 10050, 20));  // same price, later
    // A non-crossing buy rests on the bid side.
    submit(make_order("ACME", Side::Buy, OrderType::Limit, 9900, 40));
    // A second symbol has its own independent book.
    submit(make_order("XYZ", Side::Sell, OrderType::Limit, 2500, 100));

    std::cout << '\n';
    print_book(engine, "ACME");

    std::cout << "\nAggressive limit buy crosses two ask levels (partial fill at 101.00):\n";
    submit(make_order("ACME", Side::Buy, OrderType::Limit, 10100, 70));

    std::cout << "\nMarket sell hits the resting bid:\n";
    submit(make_order("ACME", Side::Sell, OrderType::Market, 0, 25));

    std::cout << "\nCancel the remaining ACME bid (#4), then try cancelling it again:\n";
    std::cout << "  cancel #4 -> " << (engine.cancel(4) ? "cancelled" : "not found") << '\n';
    std::cout << "  cancel #4 -> " << (engine.cancel(4) ? "cancelled" : "not found") << '\n';

    std::cout << '\n';
    print_book(engine, "ACME");
    print_book(engine, "XYZ");

    std::cout << "\nAll trades (" << engine.trades().size() << "):\n";
    print_trades(engine.trades());
    return 0;
}

std::string upper(std::string s) {
    for (char& c : s) c = static_cast<char>(std::toupper(static_cast<unsigned char>(c)));
    return s;
}

int run_cli() {
    MatchingEngine engine;
    std::cout << "Commands:\n"
                 "  BUY|SELL <symbol> LIMIT <price> <qty>\n"
                 "  BUY|SELL <symbol> MARKET <qty>\n"
                 "  CANCEL <order-id>\n"
                 "  BOOK <symbol>\n"
                 "  TRADES\n"
                 "  QUIT\n";
    std::string line;
    while (std::cout << "> " && std::getline(std::cin, line)) {
        std::istringstream in(line);
        std::string cmd;
        if (!(in >> cmd)) continue;
        cmd = upper(cmd);
        if (cmd == "QUIT" || cmd == "EXIT") break;
        if (cmd == "BUY" || cmd == "SELL") {
            std::string symbol, kind;
            if (!(in >> symbol >> kind)) { std::cout << "usage error\n"; continue; }
            kind = upper(kind);
            Order o;
            o.symbol = upper(symbol);
            o.side = cmd == "BUY" ? Side::Buy : Side::Sell;
            if (kind == "LIMIT") {
                double price = 0;
                if (!(in >> price >> o.quantity)) { std::cout << "usage error\n"; continue; }
                o.type = OrderType::Limit;
                o.price_cents = static_cast<std::int64_t>(std::llround(price * 100.0));
            } else if (kind == "MARKET") {
                if (!(in >> o.quantity)) { std::cout << "usage error\n"; continue; }
                o.type = OrderType::Market;
            } else {
                std::cout << "unknown order type: " << kind << '\n';
                continue;
            }
            print_result(o, engine.submit(o));
        } else if (cmd == "CANCEL") {
            std::uint64_t id = 0;
            if (in >> id)
                std::cout << (engine.cancel(id) ? "cancelled\n" : "not found\n");
            else
                std::cout << "usage error\n";
        } else if (cmd == "BOOK") {
            std::string symbol;
            if (in >> symbol) print_book(engine, upper(symbol));
            else std::cout << "usage error\n";
        } else if (cmd == "TRADES") {
            print_trades(engine.trades());
        } else {
            std::cout << "unknown command: " << cmd << '\n';
        }
    }
    return 0;
}

}  // namespace

// JSON-lines protocol on stdin/stdout (see protocol.hpp).
// No prompts or banners: stdout carries protocol replies only.
int run_serve() {
    MatchingEngine engine;
    std::string line;
    while (std::getline(std::cin, line)) {
        if (line.empty()) continue;
        std::cout << handle_protocol_line(engine, line) << '\n' << std::flush;
        if (line.find("\"quit\"") != std::string::npos) break;
    }
    return 0;
}

int main(int argc, char** argv) {
    if (argc > 1 && std::string(argv[1]) == "--cli") return run_cli();
    if (argc > 1 && std::string(argv[1]) == "--serve") return run_serve();
    if (argc > 1 && (std::string(argv[1]) == "--help" || std::string(argv[1]) == "-h")) {
        std::cout << "Usage: stock_exchange [--cli|--serve]\n"
                     "  (no args)  run the scripted demo\n"
                     "  --cli      interactive command line\n"
                     "  --serve    JSON-lines protocol on stdin/stdout for other processes\n";
        return 0;
    }
    return run_demo();
}
