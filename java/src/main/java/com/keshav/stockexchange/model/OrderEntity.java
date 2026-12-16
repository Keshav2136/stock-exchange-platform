package com.keshav.stockexchange.model;

import com.keshav.stockexchange.model.Enums.OrderStatus;
import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;

/**
 * One order. Orders belong either to the demo account ("demo") or to the
 * simulated market maker ("market-maker") whose seeded resting orders
 * provide the liquidity the demo account trades against.
 */
@Entity
@Table(name = "orders", indexes = {
        @Index(name = "idx_orders_book", columnList = "symbol,side,status,limit_price,created_at")
})
public class OrderEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String owner;

    @Column(nullable = false, length = 12)
    private String symbol;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private Side side;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 8)
    private OrderType type;

    /** Null for market orders. */
    @Column(name = "limit_price", precision = 19, scale = 2)
    private BigDecimal limitPrice;

    @Column(nullable = false)
    private long quantity;

    @Column(nullable = false)
    private long filledQuantity;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private OrderStatus status;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant updatedAt;

    protected OrderEntity() {
    }

    public OrderEntity(String owner, String symbol, Side side, OrderType type,
                       BigDecimal limitPrice, long quantity) {
        this.owner = owner;
        this.symbol = symbol;
        this.side = side;
        this.type = type;
        this.limitPrice = limitPrice;
        this.quantity = quantity;
        this.filledQuantity = 0;
        this.status = OrderStatus.OPEN;
        this.createdAt = Instant.now();
        this.updatedAt = this.createdAt;
    }

    public long remainingQuantity() {
        return quantity - filledQuantity;
    }

    /** Record a fill and move the status along. */
    public void applyFill(long fillQuantity) {
        this.filledQuantity += fillQuantity;
        this.status = remainingQuantity() == 0 ? OrderStatus.FILLED : OrderStatus.PARTIALLY_FILLED;
        this.updatedAt = Instant.now();
    }

    public void markCancelled() {
        this.status = OrderStatus.CANCELLED;
        this.updatedAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getOwner() {
        return owner;
    }

    public String getSymbol() {
        return symbol;
    }

    public Side getSide() {
        return side;
    }

    public OrderType getType() {
        return type;
    }

    public BigDecimal getLimitPrice() {
        return limitPrice;
    }

    public long getQuantity() {
        return quantity;
    }

    public long getFilledQuantity() {
        return filledQuantity;
    }

    public OrderStatus getStatus() {
        return status;
    }

    /** UTC timestamp for display in templates. */
    public String getCreatedAtText() {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneOffset.UTC).format(createdAt);
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
