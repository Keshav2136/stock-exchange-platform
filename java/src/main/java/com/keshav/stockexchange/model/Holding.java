package com.keshav.stockexchange.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.UniqueConstraint;

import java.math.BigDecimal;

/**
 * Shares of one symbol held by the demo account. Like cash, shares are
 * split into available and reserved (reserved backs open limit sells),
 * which prevents selling the same shares twice.
 */
@Entity
@Table(name = "holdings", uniqueConstraints = @UniqueConstraint(columnNames = {"owner", "symbol"}))
public class Holding {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String owner;

    @Column(nullable = false, length = 12)
    private String symbol;

    @Column(nullable = false)
    private long quantityAvailable;

    @Column(nullable = false)
    private long quantityReserved;

    /** Weighted average purchase price of the shares currently held. */
    @Column(nullable = false, precision = 19, scale = 4)
    private BigDecimal averageCost;

    protected Holding() {
    }

    public Holding(String owner, String symbol) {
        this.owner = owner;
        this.symbol = symbol;
        this.quantityAvailable = 0;
        this.quantityReserved = 0;
        this.averageCost = BigDecimal.ZERO;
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

    public long getQuantityAvailable() {
        return quantityAvailable;
    }

    public void setQuantityAvailable(long quantityAvailable) {
        this.quantityAvailable = quantityAvailable;
    }

    public long getQuantityReserved() {
        return quantityReserved;
    }

    public void setQuantityReserved(long quantityReserved) {
        this.quantityReserved = quantityReserved;
    }

    public long getQuantityTotal() {
        return quantityAvailable + quantityReserved;
    }

    public BigDecimal getAverageCost() {
        return averageCost;
    }

    public void setAverageCost(BigDecimal averageCost) {
        this.averageCost = averageCost;
    }
}
