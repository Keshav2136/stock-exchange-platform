# Stock Exchange Platform - Java Web App (Simulation)

The Java part of the [Stock Exchange Platform](../README.md) repository: a
full-stack simulated stock exchange web application built with Java 21,
Spring Boot 3.3.5, Thymeleaf, Spring Data JPA and an H2 file database. Its
sibling parts are `../cpp/` (C++17 matching engine) and `../python-quant/`
(Python quant simulator); this app is self-contained and runs on its own
with its own embedded matching engine and seeded order book.

![Demo: limit order partially fills, book and portfolio update](../docs/demo.gif)

![Dashboard](../docs/screenshots/dashboard.png)

**This is a paper-trading simulation.** The symbols are fictional, prices are
seeded locally, there is one shared demo account with no authentication, and
no real securities or money are involved; optional market-data
configuration below is display/reference only and off by default. It is a portfolio /
learning project, not a trading system.

## What it does

- **Dashboard** (`/`): all symbols with last price, change vs the seeded
  reference price, best bid/ask, spread and traded volume, plus an account
  summary and recent trades.
- **Trade** (`/trade`): order form for buy/sell, limit/market, quantity and
  limit price, with the live order book and recent trades for the symbol.
- **Order book** (`/orderbook`): resting limit orders aggregated into price
  levels with cumulative quantity.
- **My orders** (`/orders`): every demo-account order with filled/remaining
  quantities and status; open orders can be cancelled.
- **Trades** (`/trades`): executions produced by the matching engine.
- **Portfolio** (`/portfolio`): cash available/reserved, holdings with
  available/reserved shares, average cost, market value, unrealised P&L and
  total equity.
- **JSON API** under `/api` (below).

## Matching and accounting rules

- **Price-time priority**: an incoming order trades against the best-priced
  resting order on the opposite side, oldest first at each price, and
  executes at the resting order's price (so a crossing limit order can get
  price improvement, refunded to available cash).
- **Limit orders** that do not fully fill rest in the book as `OPEN` or
  `PARTIALLY_FILLED`. **Market orders** are immediate-or-cancel: they execute
  against the book and any unfilled remainder is cancelled.
- **Reservations**: placing a limit buy reserves `limitPrice * quantity` cash;
  placing a limit sell reserves the shares. Fills and cancels release the
  reservation, so open orders are always fully backed and the same cash or
  shares cannot be spent twice. Orders the account cannot back are rejected.
- **Self-trade prevention**: your own resting orders never match your new
  orders.
- **Liquidity**: on first run the app seeds five fictional symbols
  (ACME, HELX, NOVA, ORBT, QBIT), a demo account with 100,000.00 paper cash
  and 50 ACME shares (average cost 95.00), and a ladder of resting
  market-maker orders around each reference price. Prices move only when
  orders match; the market-maker ladder is finite and is not replenished.
- Order placement and cancellation are serialised inside one transaction on
  a single app instance. A multi-instance deployment would need database
  locking or a dedicated matching process.

## Matching engine switch: Java (default) or C++

Default `matching.engine=java`: pure Java matching, zero setup, the C++
engine is not needed. With `matching.engine=cpp`, matching is delegated
to the C++ engine in `../cpp/`: Java starts it as a child process
(`ProcessBuilder`, JSON lines on stdin/stdout), replays every resting
database order into it oldest first, sends each new order to it, and
applies the returned fills to the existing reservations/ledger here.
Build the engine first, then enable the switch:

```bash
cmake -S ../cpp -B ../cpp/build && cmake --build ../cpp/build
MATCHING_ENGINE=cpp mvn spring-boot:run
```

Fail closed: if the C++ engine cannot start, times out
(`matching.engine.timeout-ms`, default 5000) or dies, the order is
rejected cleanly and the transaction rolls back; there is no silent
fallback to Java matching in cpp mode, and later orders keep being
rejected until the app restarts. The database remains the source of
truth; restarting replays the resting book into a fresh engine. Paper
only in both modes. See
[../docs/architecture-note.md](../docs/architecture-note.md).

## Run it

Requires JDK 21 and Maven 3.9+. Run from this `java/` directory:

```bash
mvn spring-boot:run
# then open http://127.0.0.1:8093/
```

Or build and run the jar:

```bash
mvn package
java -jar target/spring-boot-stock-exchange-webapp-0.1.0.jar
```

Data persists in an H2 file database under `./data/` (created on first run),
so orders, trades and the portfolio survive restarts. Delete the `data`
folder to reset the simulation to its seeded state. To use PostgreSQL/MySQL
instead, change the `spring.datasource.*` lines in
`src/main/resources/application.properties` and add the driver dependency.

## JSON API

```bash
curl http://127.0.0.1:8093/api/health
curl http://127.0.0.1:8093/api/symbols
curl http://127.0.0.1:8093/api/symbols/ACME/book
curl http://127.0.0.1:8093/api/portfolio
curl http://127.0.0.1:8093/api/orders
curl http://127.0.0.1:8093/api/trades

# Place a limit buy (201 with the order; 400 with {"error": ...} if rejected)
curl -X POST http://127.0.0.1:8093/api/orders \
  -H 'Content-Type: application/json' \
  -d '{"symbol":"ACME","side":"BUY","type":"LIMIT","quantity":10,"limitPrice":100.50}'

# Market sell (omit limitPrice)
curl -X POST http://127.0.0.1:8093/api/orders \
  -H 'Content-Type: application/json' \
  -d '{"symbol":"ACME","side":"SELL","type":"MARKET","quantity":5}'

# Cancel an open order
curl -X POST http://127.0.0.1:8093/api/orders/1/cancel
```

## Tests

```bash
mvn test
```

The tests cover price-time priority, execution at the resting price with
price improvement, partial fills resting in the book, cash/share reservation
and release on cancel, market-order immediate-or-cancel behaviour,
self-trade prevention, rejection of unbacked orders, and the web pages and
JSON API via MockMvc. They also cover the C++ engine client/gateway,
fail-closed rejection when the engine binary is missing, and (when the
C++ binary is built) an end-to-end cpp-mode match.

## Layout

```
src/main/java/com/keshav/stockexchange/
  StockExchangeApplication.java
  model/    Stock, Account, Holding, OrderEntity, Trade, Enums
  repo/     Spring Data JPA repositories (book queries encode price-time order)
  service/  ExchangeService (matching + ledger), SeedData
  engine/   CppEngineClient + EngineGateway (optional C++ matching)
  web/      WebController (Thymeleaf pages), ApiController (JSON API)
src/main/resources/
  templates/  dashboard, trade, orderbook, orders, trades, portfolio, layout
  static/css/app.css
  application.properties
src/test/java/com/keshav/stockexchange/
  ExchangeServiceTest.java, WebAndApiTest.java
```

## Known limitations

- Single shared demo account, no login, no per-user portfolios.
- Market-maker liquidity is seeded once and finite; once a price level is
  consumed it does not refill, and there is no price simulation between trades.
- No short selling, margin, fees, taxes, corporate actions or order types
  beyond limit/market.
- H2 is for local/demo use; swap in a real database for anything beyond that.

## Market data configuration (optional, off by default)

`application.properties` carries `marketdata.*` settings, all
environment-driven (see `../.env.example`):

- `MARKETDATA_PROVIDER=none` (default): seeded fictional prices only.
- `yahoo`: delayed NSE/BSE reference quotes (`.NS`/`.BO`), no keys.
  Reference implementation: `../python-quant/quant/market_data.py`
  (`YahooFinanceFetcher`). This app does not poll Yahoo automatically;
  wiring a scheduled refresh of reference prices is future work.
  Yahoo's endpoint is unofficial, delayed and rate-limited.
- `angelone`: Angel One SmartAPI live-feed stub for demat holders.
  Set `ANGEL_ONE_API_KEY`, `ANGEL_ONE_CLIENT_CODE`, `ANGEL_ONE_MPIN`,
  `ANGEL_ONE_TOTP_SECRET` in the environment only, never in properties
  files or git. No login/feed is implemented yet.
- `MARKETDATA_SYMBOLS`, `MARKETDATA_EXCHANGE` (NSE/BSE) and
  `MARKETDATA_POLL_SECONDS` select symbols and refresh cadence.

Market data, when enabled, is for display/paper reference only; the
matching engine and ledger remain local simulation.
