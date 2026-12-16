# Stock Exchange Platform

One repository, three parts. Paper-trading simulation only: matching,
orders and portfolios are local and fictional, and nothing here places
real trades or touches real money.

- `cpp/` C++17 matching engine: price-time priority order book, limit/market orders, cancel, partial fills, trades, CLI/demo, tests.
- `java/` Spring Boot full-stack web app: dashboard, order form, order book, trades, portfolio, JPA/H2, JSON API.
- `python-quant/` Python quant simulator: price simulation, strategies, backtesting, risk metrics, plus market-data adapters.

![Demo: limit order partially fills, book and portfolio update](docs/demo.gif)

*Demo (paper data, rendered from a real run): BUY 150 ACME @ 100.50 fills
100 against the best ask, the remaining 50 rests in the book, and the
portfolio updates. The matching decision in that run came from the C++
engine (`matching.engine=cpp`, below).*

![Java web app dashboard](docs/screenshots/dashboard.png)

## Matching engine: Java by default, C++ opt-in

Default is pure Java, zero setup: `matching.engine=java` and the Spring
Boot app matches orders itself. To delegate matching to the C++ engine
instead, build it and flip one switch:

```bash
cmake -S cpp -B cpp/build && cmake --build cpp/build
cd java
MATCHING_ENGINE=cpp mvn spring-boot:run
```

In cpp mode Java spawns the C++ binary (`--serve`, JSON lines on
stdin/stdout), replays the resting book into it, sends each new order to
it, and applies the returned fills to the existing cash/share ledger.
Fail closed: if the engine cannot start or times out, orders are
rejected cleanly rather than silently matched in Java. Paper only
either way. Details in [java/README.md](java/README.md).

## Design notes

- [Architecture note](docs/architecture-note.md): why three languages,
  the matching rules, why the C++ engine is config-gated, limitations
  and next improvements.

## Market data (NSE/BSE)

Optional reference prices for Indian stocks, display/backtest input only:

- **Yahoo Finance (default, free, no keys): delayed** NSE (`.NS`) / BSE
  (`.BO`) quotes and history via `python-quant/quant/market_data.py`
  (`YahooFinanceFetcher`). Unofficial endpoint: delayed, rate-limited,
  may change or break; respect Yahoo's terms, no redistribution.
- **Angel One SmartAPI (live, stub):** free real-time feed for Angel One
  demat holders. `AngelOneAdapter` reads `ANGEL_ONE_API_KEY`,
  `ANGEL_ONE_CLIENT_CODE`, `ANGEL_ONE_MPIN`, `ANGEL_ONE_TOTP_SECRET`
  from the environment and builds request payloads, but does not log
  in or stream ticks yet. Use only your own account; never commit keys
  (see `.env.example`, `.env` is git-ignored).
- Finviz and similar screeners are US-market focused and offer no free
  official API for NSE/BSE, so they are not used here.

```bash
cd python-quant
python3 -m quant.market_data RELIANCE TCS --exchange NSE
python3 -m quant.market_data RELIANCE --history 1mo
python3 -m unittest discover -s tests -v   # offline, mocked providers
```

## How to use this repository

Clone it, then run the part you want. The Java app is the one with a
browser interface. Everything is paper trading with fictional money.

### 1. Web app (start here)

Needs Java 21 and Maven.

```bash
git clone https://github.com/Keshav2136/stock-exchange-platform.git
cd stock-exchange-platform/java
mvn test
mvn spring-boot:run
```

Open http://localhost:8093/ in your browser. From the dashboard you
can place buy/sell orders, view the order book, see your trades, and
check your portfolio. Data is stored locally in H2 under `java/data/`;
delete that folder to reset. Stop the app with Ctrl+C.

### 2. C++ matching engine

Needs CMake and a C++17 compiler.

```bash
cd stock-exchange-platform/cpp
cmake -S . -B build
cmake --build build
ctest --test-dir build
./build/stock_exchange
```

### 3. Python quant simulator

Needs Python 3.10+. Standard library only, nothing to install.

```bash
cd stock-exchange-platform/python-quant
python3 demo.py
python3 -m unittest discover -s tests -v
python3 -m quant.market_data RELIANCE TCS --exchange NSE
```

See each folder README for details.
