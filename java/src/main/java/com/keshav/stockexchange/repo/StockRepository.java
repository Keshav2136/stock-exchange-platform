package com.keshav.stockexchange.repo;

import com.keshav.stockexchange.model.Stock;
import org.springframework.data.jpa.repository.JpaRepository;

public interface StockRepository extends JpaRepository<Stock, String> {
}
