package com.trendvane.trading;

import com.trendvane.shared.Paged;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/trading")
class TradingController {

    /** type: MARKET (default), LIMIT or STOP; price is required for LIMIT and STOP and absent for MARKET. */
    record PlaceOrder(@NotBlank String symbol, @NotBlank String side, String type, @DecimalMin(value = "0", inclusive = false) BigDecimal price,
                      @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal volume,
                      @NotNull @DecimalMin(value = "0", inclusive = false) BigDecimal stopLoss,
                      @DecimalMin(value = "0", inclusive = false) BigDecimal takeProfit, UUID analysisId) {
    }

    record KillSwitch(@NotNull Boolean enabled, Boolean closePositions) {
    }

    /** Editable limits; the kill switch has its own endpoint. */
    record RiskLimits(@NotNull @DecimalMin("0.01") @DecimalMax("5") BigDecimal maxRiskPctPerTrade,
                      @NotNull @DecimalMin("0.01") @DecimalMax("50") BigDecimal maxLot,
                      @NotNull @Min(1) @Max(50) Integer maxOpenPositions,
                      @NotNull @DecimalMin("1") @DecimalMax("100") BigDecimal maxExposurePctPerInstrument,
                      @NotNull @DecimalMin("0.5") @DecimalMax("50") BigDecimal maxDailyLossPct) {
    }

    private final TradingService trading;

    TradingController(TradingService trading) {
        this.trading = trading;
    }

    @GetMapping("/account")
    TradingService.AccountDto account() {
        return trading.account(CurrentUser.id());
    }

    @PostMapping("/account/reset")
    TradingService.AccountDto resetAccount() {
        return trading.resetAccount(CurrentUser.id());
    }

    @GetMapping("/position-size")
    RiskEngine.Size positionSize(@RequestParam String symbol, @RequestParam String side, @RequestParam BigDecimal stopLoss,
                                 @RequestParam(required = false) BigDecimal riskPct,
                                 @RequestParam(required = false) BigDecimal price) { // a limit or stop price; default: the market
        return trading.positionSize(CurrentUser.id(), symbol, side, price, stopLoss, riskPct);
    }

    /**
     * Order on the simulated account: a market order fills now; a limit or stop order is checked now, stored as PENDING
     * and checked again when its price is reached. Rejections are stored and answered with 422 and a stable code.
     */
    @PostMapping("/orders")
    ResponseEntity<TradingService.OrderDto> place(@RequestHeader("Idempotency-Key") String key, @Valid @RequestBody PlaceOrder req) {
        if (key.isBlank() || key.length() > 100) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Idempotency-Key must be 1-100 characters.");
        }
        TradingService.OrderDto o = trading.placeOrder(CurrentUser.id(), key, new TradingService.OrderRequest(
            req.symbol(), req.side(), req.type(), req.price(), req.volume(), req.stopLoss(), req.takeProfit(), req.analysisId()));
        if (o.status().equals("RISK_REJECTED")) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, o.rejectCode(), o.rejectDetail(),
                Map.of("orderId", o.id(), "mode", TradingService.MODE));
        }
        return ResponseEntity.status(HttpStatus.CREATED).body(o);
    }

    @GetMapping("/orders")
    Paged<TradingService.OrderDto> orders(@RequestParam(defaultValue = "0") int page) {
        return trading.orders(CurrentUser.id(), page);
    }

    @PostMapping("/orders/{id}/cancel")
    TradingService.OrderDto cancel(@PathVariable UUID id) {
        return trading.cancelOrder(CurrentUser.id(), id);
    }

    @GetMapping("/positions")
    Paged<TradingService.PositionDto> positions(@RequestParam(defaultValue = "OPEN") String status,
                                                @RequestParam(defaultValue = "0") int page) {
        return trading.positions(CurrentUser.id(), status, page);
    }

    @PostMapping("/positions/{id}/close")
    TradingService.PositionDto close(@PathVariable UUID id) {
        return trading.closePosition(CurrentUser.id(), id);
    }

    @GetMapping("/risk-profile")
    RiskProfile riskProfile() {
        return trading.riskProfile(CurrentUser.id());
    }

    @PutMapping("/risk-profile")
    RiskProfile updateRiskProfile(@Valid @RequestBody RiskLimits l) {
        return trading.updateRiskProfile(CurrentUser.id(), new RiskProfile(l.maxRiskPctPerTrade(), l.maxLot(),
            l.maxOpenPositions(), l.maxExposurePctPerInstrument(), l.maxDailyLossPct(), false));
    }

    @PostMapping("/kill-switch")
    TradingService.KillSwitchResult killSwitch(@Valid @RequestBody KillSwitch req) {
        return trading.killSwitch(CurrentUser.id(), req.enabled(), Boolean.TRUE.equals(req.closePositions()));
    }
}
