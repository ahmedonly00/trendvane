package com.trendvane.backtest;

import com.trendvane.audit.AuditService;
import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import com.trendvane.marketdata.Candle;
import com.trendvane.marketdata.CandleSeries;
import com.trendvane.marketdata.DataStatus;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Timeframe;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.Paged;
import com.trendvane.shared.RateLimiter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

@Service
public class BacktestService {

    static final int MIN_BARS = 300;   // EMA(200) needs a warm-up before most strategies can trade
    static final int MAX_BARS = 5000;  // one Twelve Data request; Binance pages to it
    static final int DEFAULT_BARS = 2000;
    static final int PAGE_SIZE = 20;

    public record Validation(boolean valid, List<String> errors) {
    }

    public record StrategyDto(UUID id, String name, StrategyDefinition definition, Instant createdAt) {
    }

    public record BacktestDto(UUID id, UUID strategyId, String strategyName, StrategyDefinition definition, String symbol,
                              String timeframe, BacktestEngine.Costs costs, String dataSource, BacktestEngine.Metrics metrics,
                              List<BacktestEngine.EquityPoint> equity, List<BacktestEngine.Trade> trades, Instant createdAt) {
    }

    public record BacktestSummary(UUID id, UUID strategyId, String strategyName, String symbol, String timeframe,
                                  BacktestEngine.Metrics metrics, Instant createdAt) {
    }

    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final InstrumentService instruments;
    private final MarketDataService market;
    private final RateLimiter rateLimiter;
    private final AuditService audit;

    BacktestService(JdbcTemplate jdbc, ObjectMapper json, InstrumentService instruments, MarketDataService market,
                    RateLimiter rateLimiter, AuditService audit) {
        this.jdbc = jdbc;
        this.json = json;
        this.instruments = instruments;
        this.market = market;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
    }

    // ------------------------------------------------------------------ strategies

    public Validation validate(StrategyDefinition d) {
        List<String> errors = StrategyValidator.validate(d);
        return new Validation(errors.isEmpty(), errors);
    }

    public StrategyDto createStrategy(UUID userId, String name, StrategyDefinition d) {
        String n = name == null ? "" : name.trim();
        if (n.isEmpty() || n.length() > 80) throw invalid(List.of("name: required, at most 80 characters"));
        List<String> errors = StrategyValidator.validate(d);
        if (!errors.isEmpty()) throw invalid(errors);
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO strategies (id, user_id, name, definition) VALUES (?,?,?,?::jsonb)",
            id, userId, n, json.writeValueAsString(d));
        audit.record(userId, "STRATEGY_CREATED", "strategy", id, Map.of("name", n));
        return strategy(userId, id);
    }

    public Paged<StrategyDto> strategies(UUID userId, int page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM strategies WHERE user_id = ?", Long.class, userId);
        return new Paged<>(total, Math.max(page, 0), PAGE_SIZE, jdbc.query(
            "SELECT * FROM strategies WHERE user_id = ? ORDER BY created_at DESC, id LIMIT ? OFFSET ?",
            (rs, i) -> strategyDto(rs), userId, PAGE_SIZE, Paged.offset(page, PAGE_SIZE)));
    }

    public StrategyDto strategy(UUID userId, UUID id) {
        return jdbc.query("SELECT * FROM strategies WHERE id = ? AND user_id = ?", (rs, i) -> strategyDto(rs), id, userId)
            .stream().findFirst().orElseThrow(() -> ApiException.notFound("Strategy"));
    }

    /** Past backtests keep their copy of the definition; their link to the strategy is cleared. */
    public void deleteStrategy(UUID userId, UUID id) {
        if (jdbc.update("DELETE FROM strategies WHERE id = ? AND user_id = ?", id, userId) == 0) throw ApiException.notFound("Strategy");
        audit.record(userId, "STRATEGY_DELETED", "strategy", id, Map.of());
    }

    // ------------------------------------------------------------------ backtests

    public BacktestDto run(UUID userId, UUID strategyId, String symbol, Integer bars, BacktestEngine.Costs costs) {
        rateLimiter.check("backtest:" + userId, 30, Duration.ofHours(1)); // each run may fetch history from the data vendor
        StrategyDto s = strategy(userId, strategyId);
        Instrument inst = instruments.require(symbol);
        if (!BacktestEngine.supported(inst)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", inst.symbol() + " has no USD conversion for backtests");
        }
        int n = bars == null ? DEFAULT_BARS : bars;
        if (n < MIN_BARS || n > MAX_BARS) throw invalid(List.of("bars: between " + MIN_BARS + " and " + MAX_BARS));

        CandleSeries series = market.series(inst.symbol(), Timeframe.parse(s.definition().timeframe()), n);
        List<Candle> data = series.completeCandles();
        if (series.dataStatus() == DataStatus.UNAVAILABLE || data.isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "NO_MARKET_DATA",
                "No market data for " + inst.symbol() + ". No backtest is run without verified data.");
        }
        if (data.size() < MIN_BARS) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "INSUFFICIENT_HISTORY",
                "Only " + data.size() + " complete bars are available; a backtest needs at least " + MIN_BARS + ".");
        }
        BacktestEngine.Costs c = costs == null ? defaultCosts(inst, data.getLast().close()) : checked(costs, data.getLast().close());
        BacktestEngine.Result r = BacktestEngine.run(inst, s.definition(), data, c);

        UUID id = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO backtests (id, user_id, strategy_id, strategy_name, definition, symbol, timeframe, costs, data_source,
              metrics, equity, trades) VALUES (?,?,?,?,?::jsonb,?,?,?::jsonb,?,?::jsonb,?::jsonb,?::jsonb)""",
            id, userId, s.id(), s.name(), json.writeValueAsString(s.definition()), inst.symbol(), s.definition().timeframe(),
            json.writeValueAsString(c), series.source(), json.writeValueAsString(r.metrics()), json.writeValueAsString(r.equity()),
            json.writeValueAsString(r.trades()));
        audit.record(userId, "BACKTEST_RUN", "backtest", id, Map.of("strategy", s.id(), "symbol", inst.symbol(),
            "bars", data.size(), "trades", r.metrics().trades()));
        return backtest(userId, id);
    }

    public Paged<BacktestSummary> backtests(UUID userId, int page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM backtests WHERE user_id = ?", Long.class, userId);
        return new Paged<>(total, Math.max(page, 0), PAGE_SIZE, jdbc.query("""
            SELECT id, strategy_id, strategy_name, symbol, timeframe, metrics, created_at FROM backtests
            WHERE user_id = ? ORDER BY created_at DESC, id LIMIT ? OFFSET ?""",
            (rs, i) -> new BacktestSummary(rs.getObject("id", UUID.class), rs.getObject("strategy_id", UUID.class),
                rs.getString("strategy_name"), rs.getString("symbol"), rs.getString("timeframe"),
                json.readValue(rs.getString("metrics"), BacktestEngine.Metrics.class), rs.getTimestamp("created_at").toInstant()),
            userId, PAGE_SIZE, Paged.offset(page, PAGE_SIZE)));
    }

    public BacktestDto backtest(UUID userId, UUID id) {
        return jdbc.query("SELECT * FROM backtests WHERE id = ? AND user_id = ?", (rs, i) -> new BacktestDto(
                rs.getObject("id", UUID.class), rs.getObject("strategy_id", UUID.class), rs.getString("strategy_name"),
                json.readValue(rs.getString("definition"), StrategyDefinition.class), rs.getString("symbol"),
                rs.getString("timeframe"), json.readValue(rs.getString("costs"), BacktestEngine.Costs.class),
                rs.getString("data_source"), json.readValue(rs.getString("metrics"), BacktestEngine.Metrics.class),
                json.readValue(rs.getString("equity"), new TypeReference<List<BacktestEngine.EquityPoint>>() { }),
                json.readValue(rs.getString("trades"), new TypeReference<List<BacktestEngine.Trade>>() { }),
                rs.getTimestamp("created_at").toInstant()), id, userId)
            .stream().findFirst().orElseThrow(() -> ApiException.notFound("Backtest"));
    }

    /**
     * Defaults per asset class, in price units: forex and gold use the same fixed spreads as paper trading
     * (1 pip, 30 pips), indices 2 points, crypto 0.02% of the price; slippage is half the spread. Commission per lot,
     * round trip: 7 USD for forex and gold (typical ECN), 0.1% of one lot's value for crypto, none for indices.
     */
    static BacktestEngine.Costs defaultCosts(Instrument inst, BigDecimal lastPrice) {
        int prec = inst.pricePrecision();
        BigDecimal spread = switch (inst.assetClass()) {
            case "FX" -> inst.pipSize();
            case "METAL" -> inst.pipSize().multiply(BigDecimal.valueOf(30));
            case "INDEX" -> inst.pipSize().multiply(BigDecimal.valueOf(2));
            default -> lastPrice.multiply(new BigDecimal("0.0002")).max(inst.pipSize());
        };
        spread = spread.setScale(prec, RoundingMode.HALF_UP);
        BigDecimal commission = switch (inst.assetClass()) {
            case "FX", "METAL" -> new BigDecimal("7.00");
            case "CRYPTO" -> lastPrice.multiply(inst.contractSize()).multiply(new BigDecimal("0.001")).setScale(2, RoundingMode.HALF_UP);
            default -> BigDecimal.ZERO.setScale(2);
        };
        return new BacktestEngine.Costs(spread, spread.divide(BigDecimal.TWO, prec, RoundingMode.HALF_UP), commission);
    }

    private static BacktestEngine.Costs checked(BacktestEngine.Costs c, BigDecimal lastPrice) {
        BigDecimal cap = lastPrice.multiply(new BigDecimal("0.05")); // a cost above 5% of the price is a typo, not a market
        boolean ok = c.spread() != null && c.slippage() != null && c.commissionPerLot() != null
            && c.spread().signum() >= 0 && c.slippage().signum() >= 0 && c.commissionPerLot().signum() >= 0
            && c.spread().compareTo(cap) <= 0 && c.slippage().compareTo(cap) <= 0;
        if (!ok) throw invalid(List.of("costs: spread, slippage and commissionPerLot must be 0 or more; spread and slippage at most 5% of the price"));
        return c;
    }

    private StrategyDto strategyDto(ResultSet rs) throws SQLException {
        return new StrategyDto(rs.getObject("id", UUID.class), rs.getString("name"),
            json.readValue(rs.getString("definition"), StrategyDefinition.class), rs.getTimestamp("created_at").toInstant());
    }

    private static ApiException invalid(List<String> errors) {
        return new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", errors.getFirst(), Map.of("errors", errors));
    }
}
