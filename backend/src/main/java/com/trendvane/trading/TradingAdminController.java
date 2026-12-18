package com.trendvane.trading;

import com.trendvane.shared.CurrentUser;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** ADMIN role enforced for /api/v1/admin/** in SecurityConfig. */
@RestController
@RequestMapping("/api/v1/admin")
class TradingAdminController {

    record Halt(boolean halted) {
    }

    private final TradingService trading;

    TradingAdminController(TradingService trading) {
        this.trading = trading;
    }

    @GetMapping("/trading-halt")
    Map<String, Boolean> halted() {
        return Map.of("halted", trading.halted());
    }

    @PutMapping("/trading-halt")
    Map<String, Boolean> halt(@RequestBody Halt req) {
        trading.setHalted(CurrentUser.id(), req.halted());
        return Map.of("halted", trading.halted());
    }

    @GetMapping("/users")
    TradingService.AdminUsers users(@RequestParam(defaultValue = "0") int page) {
        return trading.adminUsers(page);
    }

    @PostMapping("/reconcile")
    Map<String, List<String>> reconcile() {
        return Map.of("problems", trading.reconcile());
    }
}
