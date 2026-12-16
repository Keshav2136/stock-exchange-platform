# C++ Stock Exchange Matching Engine

A small, dependency-free C++17 simulation of a stock exchange matching
engine. It is a learning/portfolio project: it matches orders in memory
only. It is **not** connected to any real exchange, broker, market data
feed, or account, and it cannot place real trades.

## Features

- Order book with **price-time priority**: better price matches first;
  at the same price, the earlier order matches first (FIFO).
- **Limit and market orders**, buy and sell.
- **Partial fills** on both sides; trades execute at the resting
  order's price.
- **Order cancellation** by order id.
- **Multiple symbols**, each with its own independent book.
- Trade history, best bid/ask, and aggregated book depth per price level.
- Prices are stored as integer cents to avoid floating-point drift.
- **Self-trade prevention**: orders carry an owner tag; an owner never
  matches its own resting orders.
- Scripted demo, an interactive CLI, and a `--serve` JSON-lines mode so
  another process (the Java app in `matching.engine=cpp` mode) can drive
  the engine over stdin/stdout. Protocol: `include/protocol.hpp`.
- No external dependencies; tests use plain assertions-style checks.

## Matching rules

- A limit buy matches asks priced at or below its limit; a limit sell
  matches bids priced at or above its limit. Any unfilled remainder rests
  in the book.
- A market order matches whatever liquidity exists, best price first.
  Any unfilled remainder is cancelled — market orders never rest.
- Invalid orders (empty symbol, non-positive quantity, non-positive
  limit price, duplicate resting id) are rejected with an error message.

## Build and run

```sh
cmake -S . -B build
cmake --build build
ctest --test-dir build --output-on-failure
./build/stock_exchange          # scripted demo
./build/stock_exchange --cli    # interactive CLI
./build/stock_exchange --serve  # JSON-lines protocol on stdin/stdout
```

CLI commands:

```
BUY|SELL <symbol> LIMIT <price> <qty>
BUY|SELL <symbol> MARKET <qty>
CANCEL <order-id>
BOOK <symbol>
TRADES
QUIT
```

Example session:

```
> SELL ACME LIMIT 100.50 30
> BUY ACME LIMIT 101.00 10
> BOOK ACME
> TRADES
```

## Layout

```
include/matching_engine.hpp   public API (Order, Trade, MatchingEngine)
include/protocol.hpp          JSON-lines protocol for other processes
src/matching_engine.cpp       matching logic
src/protocol.cpp              protocol parsing/replies
src/main.cpp                  demo + CLI + --serve
tests/test_engine.cpp         engine tests (run via ctest)
tests/test_protocol.cpp       protocol tests (run via ctest)
CMakeLists.txt
```

## Limitations

Single-threaded, in-memory only: no persistence, networking, fees,
settlement, short-selling rules, or stop orders.
Cancel and order lookup scan the books (fine at this scale; a production
engine would index orders by id).
