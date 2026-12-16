# Architecture note: three languages, one paper exchange

This is a paper-trading simulation. Symbols, prices, cash and trades are
fictional and local; nothing here connects to a real exchange or moves
real money. The point of the project is to learn how the pieces of an
exchange fit together, so each piece is written in the language that
suits it best.

## Why three languages

- **Java / Spring Boot (`java/`)** is the product surface: web pages,
  JSON API, accounts, cash/share reservations, settlement, portfolio,
  and persistence in H2. This is the part a user actually touches, and
  Spring Boot makes it boring in a good way.
- **C++ (`cpp/`)** is the matching engine: an order book per symbol with
  price-time priority. Matching is the hot, stateful core of a real
  exchange, so it is written as a small dependency-free C++17 library
  with its own tests, CLI and demo.
- **Python (`python-quant/`)** is the research side: price simulation,
  strategies, backtesting and market-data adapters. Python is where
  quant work is normally prototyped, and it only reads data; it never
  places orders.

## Matching rules

Both engines implement the same rules. An incoming order trades against
the best-priced resting order on the opposite side, oldest first at each
price (price-time priority), and executes at the resting order's price,
so a crossing limit order can get price improvement. Limit orders that
do not fully fill rest in the book; market orders are
immediate-or-cancel. Partial fills are normal.

Two accounting rules sit around matching in the Java app. First,
reservations: placing a limit buy reserves its cash and placing a limit
sell reserves its shares, so every open order is fully backed and
cancelling releases the reservation. Second, self-trade prevention: the
demo account never matches against its own resting orders, in either
engine (the C++ engine takes an owner tag per order for this).

## Why config-gated C++ instead of a rewrite

By default (`matching.engine=java`) the Java app matches orders itself:
clone, run, done, zero setup. The C++ engine is an opt-in second
implementation of the same rules, switched on with
`matching.engine=cpp`. In that mode Java starts the C++ binary as a
child process, replays every resting database order into it oldest
first (so time priority survives), then sends each new order as one JSON
line on stdin and applies the fills from the JSON reply to the existing
ledger. Prices cross the wire as integer cents to avoid float drift.

Keeping both is deliberate. The Java engine stays the readable
reference and the database stays the source of truth; the C++ path
proves the integration boundary (protocol, id mapping, replay, failure
handling) without making the demo fragile. Failure is fail-closed: if
the engine cannot start, times out or dies, the order is rejected
cleanly and the transaction rolls back. There is no silent fallback to
Java matching in cpp mode, because the two books could then disagree
and a retried order could double-match.

## Limitations

One demo account, no authentication, seeded fictional prices, and a
simulated market maker providing liquidity. Matching is serialised in a
single process; there is no write-ahead log, no recovery of in-flight
orders beyond replaying the resting book, no fees, margin, short
selling, auctions, or market-data feed driving prices. The protocol is
request/response with no pipelining, and engine state is in memory only.

## Next improvements

Persist an order-event log so the engine can be rebuilt exactly;
add a proper load test comparing Java and C++ matching throughput;
support stop and iceberg orders; stream book updates to the browser
instead of page refreshes; and let the Python backtester replay
recorded trades from the Java app. Each of those is a bigger lesson
than it sounds, which is the point.
