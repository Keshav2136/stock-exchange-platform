package com.keshav.stockexchange;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class WebAndApiTest {

    @Autowired
    MockMvc mvc;

    @Test
    void dashboardListsSymbolsAndPrices() throws Exception {
        mvc.perform(get("/"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Market Dashboard")))
                .andExpect(content().string(containsString("ACME")))
                .andExpect(content().string(containsString("NOVA")))
                .andExpect(content().string(containsString("100.50"))); // best ACME ask
    }

    @Test
    void tradeOrderBookTradesAndPortfolioPagesRender() throws Exception {
        mvc.perform(get("/trade").param("symbol", "ACME"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Place order")))
                .andExpect(content().string(containsString("99.50"))); // best bid
        mvc.perform(get("/orderbook").param("symbol", "ACME"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Order Book")));
        mvc.perform(get("/trades")).andExpect(status().isOk());
        mvc.perform(get("/portfolio"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Total equity")))
                .andExpect(content().string(containsString("ACME")));
        mvc.perform(get("/orders")).andExpect(status().isOk());
    }

    @Test
    void placingOrderThroughFormRedirectsToOrders() throws Exception {
        mvc.perform(post("/orders")
                        .param("symbol", "ACME")
                        .param("side", "BUY")
                        .param("type", "LIMIT")
                        .param("quantity", "5")
                        .param("limitPrice", "100.50"))
                .andExpect(status().is3xxRedirection())
                .andExpect(redirectedUrl("/orders"));
        mvc.perform(get("/orders"))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("FILLED")));
    }

    @Test
    void apiPlacesCancelsAndReportsPortfolio() throws Exception {
        mvc.perform(get("/api/health"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ok"));

        mvc.perform(get("/api/symbols"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].symbol").exists());

        mvc.perform(get("/api/symbols/ACME/book"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.bids[0].price").value(99.50))
                .andExpect(jsonPath("$.asks[0].price").value(100.50));

        // Resting limit buy below the market, then cancel it via the API.
        String created = mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol":"ACME","side":"BUY","type":"LIMIT",
                                 "quantity":10,"limitPrice":90.00}
                                """))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andReturn().getResponse().getContentAsString();
        long orderId = Long.parseLong(created.replaceAll(".*\"id\":(\\d+).*", "$1"));

        mvc.perform(post("/api/orders/" + orderId + "/cancel"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        mvc.perform(get("/api/portfolio"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.cashAvailable").value(100000.00))
                .andExpect(jsonPath("$.cashReserved").value(0.00));
    }

    @Test
    void apiRejectsUnbackedOrderWith400() throws Exception {
        mvc.perform(post("/api/orders")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"symbol":"ACME","side":"SELL","type":"MARKET","quantity":9999}
                                """))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").exists());
    }
}
