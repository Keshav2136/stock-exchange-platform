package com.keshav.stockexchange.web;

import com.keshav.stockexchange.model.Enums.OrderType;
import com.keshav.stockexchange.model.Enums.Side;
import com.keshav.stockexchange.model.OrderEntity;
import com.keshav.stockexchange.service.ExchangeService;
import com.keshav.stockexchange.service.ExchangeService.OrderRejectedException;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.math.BigDecimal;

/** Server-rendered pages (Thymeleaf). */
@Controller
public class WebController {

    private final ExchangeService exchange;

    public WebController(ExchangeService exchange) {
        this.exchange = exchange;
    }

    @GetMapping("/")
    public String dashboard(Model model) {
        model.addAttribute("rows", exchange.dashboardRows());
        model.addAttribute("portfolio", exchange.portfolio());
        model.addAttribute("recentTrades", exchange.recentTrades());
        model.addAttribute("openOrderCount", exchange.openOrderCount());
        return "dashboard";
    }

    @GetMapping("/trade")
    public String trade(@RequestParam(defaultValue = "ACME") String symbol, Model model) {
        String sym = symbol.trim().toUpperCase();
        model.addAttribute("stocks", exchange.listStocks());
        model.addAttribute("symbol", sym);
        model.addAttribute("book", exchange.book(sym));
        model.addAttribute("recentTrades", exchange.recentTrades(sym));
        model.addAttribute("portfolio", exchange.portfolio());
        return "trade";
    }

    @PostMapping("/orders")
    public String placeOrder(@RequestParam String symbol,
                             @RequestParam Side side,
                             @RequestParam OrderType type,
                             @RequestParam long quantity,
                             @RequestParam(required = false) BigDecimal limitPrice,
                             RedirectAttributes redirect) {
        try {
            OrderEntity order = exchange.placeOrder(symbol, side, type, quantity, limitPrice);
            redirect.addFlashAttribute("message",
                    "Order #" + order.getId() + " " + order.getSide() + " " + order.getQuantity()
                            + " " + order.getSymbol() + " -> " + order.getStatus()
                            + " (filled " + order.getFilledQuantity() + ").");
        } catch (OrderRejectedException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/orders";
    }

    @PostMapping("/orders/{id}/cancel")
    public String cancelOrder(@PathVariable Long id, RedirectAttributes redirect) {
        try {
            OrderEntity order = exchange.cancelOrder(id);
            redirect.addFlashAttribute("message", "Order #" + order.getId() + " cancelled.");
        } catch (OrderRejectedException e) {
            redirect.addFlashAttribute("error", e.getMessage());
        }
        return "redirect:/orders";
    }

    @GetMapping("/orders")
    public String orders(Model model) {
        model.addAttribute("orders", exchange.demoOrders());
        return "orders";
    }

    @GetMapping("/orderbook")
    public String orderBook(@RequestParam(defaultValue = "ACME") String symbol, Model model) {
        String sym = symbol.trim().toUpperCase();
        model.addAttribute("stocks", exchange.listStocks());
        model.addAttribute("symbol", sym);
        model.addAttribute("book", exchange.book(sym));
        return "orderbook";
    }

    @GetMapping("/trades")
    public String trades(Model model) {
        model.addAttribute("trades", exchange.recentTrades());
        return "trades";
    }

    @GetMapping("/portfolio")
    public String portfolio(Model model) {
        model.addAttribute("portfolio", exchange.portfolio());
        model.addAttribute("openOrderCount", exchange.openOrderCount());
        return "portfolio";
    }
}
