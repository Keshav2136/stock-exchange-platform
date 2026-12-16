package com.keshav.stockexchange.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.math.BigDecimal;

/**
 * The single demo trading account. There is no authentication in this
 * simulation: every visitor trades this one paper account.
 *
 * Cash is split into available and reserved. Placing a limit buy moves
 * limitPrice * quantity from available to reserved; fills and cancels
 * release it again, so an open order can never overdraw the account.
 */
@Entity
@Table(name = "accounts")
public class Account {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, unique = true)
    private String owner;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal cashAvailable;

    @Column(nullable = false, precision = 19, scale = 2)
    private BigDecimal cashReserved;

    protected Account() {
    }

    public Account(String owner, BigDecimal startingCash) {
        this.owner = owner;
        this.cashAvailable = startingCash;
        this.cashReserved = BigDecimal.ZERO.setScale(2);
    }

    public Long getId() {
        return id;
    }

    public String getOwner() {
        return owner;
    }

    public BigDecimal getCashAvailable() {
        return cashAvailable;
    }

    public void setCashAvailable(BigDecimal cashAvailable) {
        this.cashAvailable = cashAvailable;
    }

    public BigDecimal getCashReserved() {
        return cashReserved;
    }

    public void setCashReserved(BigDecimal cashReserved) {
        this.cashReserved = cashReserved;
    }

    public BigDecimal getCashTotal() {
        return cashAvailable.add(cashReserved);
    }
}
