package com.keshav.stockexchange.repo;

import com.keshav.stockexchange.model.Holding;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;

public interface HoldingRepository extends JpaRepository<Holding, Long> {
    Optional<Holding> findByOwnerAndSymbol(String owner, String symbol);

    List<Holding> findByOwnerOrderBySymbolAsc(String owner);
}
