package com.keshav.stockexchange.repo;

import com.keshav.stockexchange.model.Enums.OrderStatus;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.OrderEntity;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;

public interface OrderRepository extends JpaRepository<OrderEntity, Long> {

    List<OrderEntity> findByOwnerOrderByCreatedAtDescIdDesc(String owner);

    /** Resting asks in price-time priority: cheapest first, then oldest. */
    List<OrderEntity> findBySymbolAndSideAndStatusInOrderByLimitPriceAscCreatedAtAscIdAsc(
            String symbol, Side side, Collection<OrderStatus> statuses);

    /** Resting bids in price-time priority: highest first, then oldest. */
    List<OrderEntity> findBySymbolAndSideAndStatusInOrderByLimitPriceDescCreatedAtAscIdAsc(
            String symbol, Side side, Collection<OrderStatus> statuses);

    long countByOwnerAndStatusIn(String owner, Collection<OrderStatus> statuses);

    /** Every resting order, oldest first (engine book replay order). */
    List<OrderEntity> findByStatusInOrderByCreatedAtAscIdAsc(Collection<OrderStatus> statuses);
}
