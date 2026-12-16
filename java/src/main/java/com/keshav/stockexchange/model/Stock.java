package com.keshav.stockexchange.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/** A fictional listed symbol in the simulation. */
@Entity
@Table(name = "stocks")
public class Stock {

    @Id
    @Column(length = 12)
    private String symbol;

    @Column(nullable = false)
    private String name;

    /** Price the symbol was seeded at; used as the day's reference ("open"). */
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal referencePrice;

    /** Last traded price; starts at the reference price. */
    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal lastPrice;

    protected Stock() {
    }

    public Stock(String symbol, String name, BigDecimal referencePrice) {
        this.symbol = symbol;
        this.name = name;
        this.referencePrice = referencePrice;
        this.lastPrice = referencePrice;
    }

    public String getSymbol() {
        return symbol;
    }

    public String getName() {
        return name;
    }

    public BigDecimal getReferencePrice() {
        return referencePrice;
    }

    public BigDecimal getLastPrice() {
        return lastPrice;
    }

    public void setLastPrice(BigDecimal lastPrice) {
        this.lastPrice = lastPrice;
    }
}
