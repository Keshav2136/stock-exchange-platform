package com.keshav.stockexchange.service;

import com.keshav.stockexchange.model.Account;
import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.Holding;
import com.keshav.stockexchange.model.OrderEntity;
import com.keshav.stockexchange.model.Stock;
import com.keshav.stockexchange.repo.AccountRepository;
import com.keshav.stockexchange.repo.HoldingRepository;
import com.keshav.stockexchange.repo.OrderRepository;
import com.keshav.stockexchange.repo.StockRepository;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;

/**
 * Seeds the simulation on first run only (when no symbols exist yet):
 * five fictional symbols, a demo account with 100,000.00 paper cash and
 * 50 ACME shares, and a ladder of resting market-maker orders around each
 * reference price so there is a book to trade against. Restarting the app
 * against the same database does not re-seed.
 */
@Component
public class SeedData implements CommandLineRunner {

    private record SeedStock(String symbol, String name, String referencePrice) {
    }

    private static final List<SeedStock> SEED_STOCKS = List.of(
            new SeedStock("ACME", "Acme Industrial", "100.00"),
            new SeedStock("HELX", "Helix Biotech", "42.50"),
            new SeedStock("NOVA", "Nova Semiconductors", "250.00"),
            new SeedStock("ORBT", "Orbital Dynamics", "75.00"),
            new SeedStock("QBIT", "Qubit Systems", "180.00"));

    /** Price offsets from the reference price, nearest level first. */
    private static final String[] OFFSETS = {"0.50", "1.00", "1.50", "2.00"};
    private static final long[] LEVEL_QUANTITIES = {100, 150, 200, 250};

    private final StockRepository stocks;
    private final AccountRepository accounts;
    private final HoldingRepository holdings;
    private final OrderRepository orders;

    public SeedData(StockRepository stocks, AccountRepository accounts,
                    HoldingRepository holdings, OrderRepository orders) {
        this.stocks = stocks;
        this.accounts = accounts;
        this.holdings = holdings;
        this.orders = orders;
    }

    @Override
    @Transactional
    public void run(String... args) {
        if (stocks.count() > 0) {
            return;
        }
        for (SeedStock seed : SEED_STOCKS) {
            BigDecimal reference = new BigDecimal(seed.referencePrice());
            stocks.save(new Stock(seed.symbol(), seed.name(), reference));
            for (int i = 0; i < OFFSETS.length; i++) {
                BigDecimal offset = new BigDecimal(OFFSETS[i]);
                orders.save(new OrderEntity(ExchangeService.MARKET_MAKER, seed.symbol(),
                        Side.BUY, OrderType.LIMIT, reference.subtract(offset),
                        LEVEL_QUANTITIES[i]));
                orders.save(new OrderEntity(ExchangeService.MARKET_MAKER, seed.symbol(),
                        Side.SELL, OrderType.LIMIT, reference.add(offset),
                        LEVEL_QUANTITIES[i]));
            }
        }
        accounts.save(new Account(ExchangeService.DEMO_OWNER, ExchangeService.STARTING_CASH));
        Holding starter = new Holding(ExchangeService.DEMO_OWNER, "ACME");
        starter.setQuantityAvailable(50);
        starter.setAverageCost(new BigDecimal("95.0000"));
        holdings.save(starter);
    }
}
