package com.keshav.stockexchange.repo;

import com.keshav.stockexchange.model.Trade;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

public interface TradeRepository extends JpaRepository<Trade, Long> {
    List<Trade> findTop50ByOrderByCreatedAtDescIdDesc();

    List<Trade> findTop50BySymbolOrderByCreatedAtDescIdDesc(String symbol);

    List<Trade> findBySymbol(String symbol);
}
