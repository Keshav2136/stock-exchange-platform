#include <iostream>
#include <string>

#include "protocol.hpp"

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

bool contains(const std::string& text, const std::string& needle) {
    return text.find(needle) != std::string::npos;
}
}  // namespace

int main() {
    MatchingEngine e;

    check(contains(handle_protocol_line(e, R"({"cmd":"ping"})"), R"("type":"pong")"), "ping");

    auto sell = handle_protocol_line(
            e, R"({"cmd":"new","client_id":41,"owner":"market-maker","symbol":"ACME",)"
               R"("side":"SELL","type":"LIMIT","price_cents":10050,"quantity":30})");
    check(contains(sell, R"("client_id":41)") && contains(sell, R"("engine_id":1)") &&
                  contains(sell, R"("resting":true)"),
          "sell ack rests");

    auto buy = handle_protocol_line(
            e, R"({"cmd":"new","client_id":42,"owner":"demo","symbol":"ACME",)"
               R"("side":"BUY","type":"LIMIT","price_cents":10100,"quantity":10})");
    check(contains(buy, R"("filled":10)"), "buy ack filled");
    check(contains(buy, R"("price_cents":10050)") &&
                  contains(buy, R"("buy_engine_id":2)") &&
                  contains(buy, R"("sell_engine_id":1)"),
          "trade at resting price");

    auto book = handle_protocol_line(e, R"({"cmd":"book","symbol":"ACME"})");
    check(contains(book, R"("asks":[{"price_cents":10050,"quantity":20,"orders":1}])"),
          "book shows remainder");

    // Self-trade prevention through the protocol.
    handle_protocol_line(e, R"({"cmd":"new","client_id":43,"owner":"demo","symbol":"ACME",)"
                            R"("side":"SELL","type":"LIMIT","price_cents":9900,"quantity":5})");
    auto own = handle_protocol_line(
            e, R"({"cmd":"new","client_id":44,"owner":"demo","symbol":"ACME",)"
               R"("side":"BUY","type":"MARKET","quantity":5})");
    check(contains(own, R"("sell_engine_id":1)"), "own ask skipped in protocol");

    check(contains(handle_protocol_line(e, R"({"cmd":"cancel","engine_id":3})"),
                   R"("removed":true)"),
          "cancel resting order");
    check(contains(handle_protocol_line(e, R"({"cmd":"cancel","engine_id":3})"),
                   R"("removed":false)"),
          "second cancel reports false");

    auto reject = handle_protocol_line(
            e, R"({"cmd":"new","client_id":45,"owner":"demo","symbol":"ACME",)"
               R"("side":"BUY","type":"LIMIT","price_cents":0,"quantity":5})");
    check(contains(reject, R"("type":"reject")") && contains(reject, R"("client_id":45)"),
          "reject carries client id");
    check(contains(handle_protocol_line(e, R"({"cmd":"wat"})"), R"("ok":false)"),
          "unknown cmd errors");
    check(contains(handle_protocol_line(e, "not json"), R"("ok":false)"),
          "garbage line errors, does not crash");
    check(contains(handle_protocol_line(e, R"({"cmd":"quit"})"), R"("type":"bye")"), "quit");

    std::cout << (failures == 0 ? "ALL TESTS PASSED" : "TESTS FAILED") << ": "
              << (checks - failures) << '/' << checks << " checks passed\n";
    return failures == 0 ? 0 : 1;
}
