package com.trendvane.backtest;

import com.trendvane.shared.CurrentUser;
import com.trendvane.shared.Paged;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class BacktestController {

    record CreateStrategy(String name, StrategyDefinition definition) {
    }

    /** bars: how many recent complete bars to replay (300 to 5000, default 2000); costs: defaults per asset class if null. */
    record RunBacktest(@NotNull UUID strategyId, @NotBlank String symbol, Integer bars, BacktestEngine.Costs costs) {
    }

    private final BacktestService backtests;

    BacktestController(BacktestService backtests) {
        this.backtests = backtests;
    }

    @PostMapping("/strategies/validate")
    BacktestService.Validation validate(@RequestBody StrategyDefinition definition) {
        return backtests.validate(definition);
    }

    @PostMapping("/strategies")
    @ResponseStatus(HttpStatus.CREATED)
    BacktestService.StrategyDto create(@RequestBody CreateStrategy req) {
        return backtests.createStrategy(CurrentUser.id(), req.name(), req.definition());
    }

    @GetMapping("/strategies")
    Paged<BacktestService.StrategyDto> strategies(@RequestParam(defaultValue = "0") int page) {
        return backtests.strategies(CurrentUser.id(), page);
    }

    @DeleteMapping("/strategies/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        backtests.deleteStrategy(CurrentUser.id(), id);
    }

    @PostMapping("/backtests")
    @ResponseStatus(HttpStatus.CREATED)
    BacktestService.BacktestDto run(@Valid @RequestBody RunBacktest req) {
        return backtests.run(CurrentUser.id(), req.strategyId(), req.symbol(), req.bars(), req.costs());
    }

    @GetMapping("/backtests")
    Paged<BacktestService.BacktestSummary> list(@RequestParam(defaultValue = "0") int page) {
        return backtests.backtests(CurrentUser.id(), page);
    }

    @GetMapping("/backtests/{id}")
    BacktestService.BacktestDto get(@PathVariable UUID id) {
        return backtests.backtest(CurrentUser.id(), id);
    }
}
