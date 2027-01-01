package com.trendvane.analysis;

import com.trendvane.audit.AuditService;
import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import com.trendvane.marketdata.CandleSeries;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.MarketHours;
import com.trendvane.marketdata.Quote;
import com.trendvane.marketdata.Timeframe;
import com.trendvane.shared.Paged;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.RateLimiter;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@Service
public class AnalysisService {

    public static final String DISCLAIMER = "Educational analysis, not investment advice.";
    private static final Logger log = LoggerFactory.getLogger(AnalysisService.class);

    public record AnalysisDto(UUID id, String symbol, String timeframe, String htfTimeframe, String status, String direction,
                              String entry, String stopLoss, String takeProfit1, String takeProfit2, String riskReward,
                              Integer confluenceScore, JsonNode facts, JsonNode interpretation, String interpretationSource,
                              String model, String engineVersion, String promptVersion, String dataSource, Instant dataAsOf,
                              Instant createdAt, String disclaimer) {
    }

    private final MarketDataService market;
    private final InstrumentService instruments;
    private final LlmClient llm;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final RateLimiter rateLimiter;
    private final AuditService audit;

    private final MarketHours hours;

    AnalysisService(MarketDataService market, InstrumentService instruments, LlmClient llm, JdbcTemplate jdbc,
                    ObjectMapper json, RateLimiter rateLimiter, AuditService audit, MarketHours hours) {
        this.market = market;
        this.instruments = instruments;
        this.llm = llm;
        this.jdbc = jdbc;
        this.json = json;
        this.rateLimiter = rateLimiter;
        this.audit = audit;
        this.hours = hours;
    }

    public AnalysisDto create(UUID userId, String symbol, String timeframe) {
        Instrument inst = instruments.require(symbol);
        Timeframe tf = Timeframe.parse(timeframe);
        rateLimiter.check("rl:analysis:" + userId, 20, Duration.ofHours(1));
        Timeframe htf = tf.higher();
        CandleSeries series = market.series(inst.symbol(), tf, 300);
        if (series.candles().isEmpty()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "DATA_UNAVAILABLE",
                "No market data for " + inst.symbol() + ". No analysis is produced without verified data.");
        }
        CandleSeries higher = htf == tf ? series : market.series(inst.symbol(), htf, 300);
        Quote quote = market.quote(inst.symbol()).orElse(null);
        long t0 = System.nanoTime();
        AnalysisEngine.Result r = AnalysisEngine.evaluate(inst, tf, htf, series.completeCandles(), higher.completeCandles(), quote, Instant.now(),
            hours.isOpen(inst));
        Map<String, Object> facts = new LinkedHashMap<>(r.facts());
        facts.put("status", r.status().name());
        String factsJson = json.writeValueAsString(facts);

        Interpretation interp = null;
        LlmClient.Reply reply = null;
        String correction = null;
        for (int attempt = 0; attempt < 2; attempt++) {
            Optional<LlmClient.Reply> got = llm.interpret(factsJson, correction);
            if (got.isEmpty()) break;
            List<String> problems = Guardrail.violations(got.get().interpretation(), factsJson);
            if (problems.isEmpty()) {
                reply = got.get();
                interp = reply.interpretation();
                break;
            }
            log.warn("Guardrail rejected LLM output for {} {}: {}", inst.symbol(), tf, problems);
            correction = String.join("; ", problems);
        }
        String source = interp == null ? "TEMPLATE" : "LLM";
        if (interp == null) interp = TemplateInterpretation.from(r);

        UUID id = UUID.randomUUID();
        AnalysisEngine.Setup s = r.setup();
        jdbc.update("""
            INSERT INTO analyses (id, user_id, symbol, timeframe, htf_timeframe, status, direction, entry, stop_loss,
              take_profit_1, take_profit_2, risk_reward, confluence_score, facts, interpretation, interpretation_source,
              llm_model, llm_input_tokens, llm_output_tokens, engine_version, prompt_version, data_source, data_as_of)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?::jsonb,?::jsonb,?,?,?,?,?,?,?,?)""",
            id, userId, inst.symbol(), tf.name(), htf.name(), r.status().name(),
            s == null ? null : s.direction(), s == null ? null : s.entry(), s == null ? null : s.stopLoss(),
            s == null ? null : s.takeProfit1(), s == null ? null : s.takeProfit2(), s == null ? null : s.riskReward(),
            s == null ? null : s.confluenceScore(), factsJson, json.writeValueAsString(interp), source,
            reply == null ? null : reply.model(), reply == null ? null : (int) reply.inputTokens(),
            reply == null ? null : (int) reply.outputTokens(), AnalysisEngine.VERSION, AnthropicLlmClient.PROMPT_VERSION,
            series.source(), series.asOf() == null ? null : Timestamp.from(series.asOf()));
        log.info("analysis {} {} {} status={} source={} tokens={}/{} ms={}", id, inst.symbol(), tf, r.status(), source,
            reply == null ? 0 : reply.inputTokens(), reply == null ? 0 : reply.outputTokens(), (System.nanoTime() - t0) / 1_000_000);
        audit.record(userId, "ANALYSIS_CREATED", "analysis", id, Map.of("symbol", inst.symbol(), "status", r.status().name(), "source", source));
        return get(userId, id);
    }

    public AnalysisDto get(UUID userId, UUID id) {
        return jdbc.query("SELECT * FROM analyses WHERE id = ? AND user_id = ?", (rs, i) -> map(rs), id, userId)
            .stream().findFirst().orElseThrow(() -> ApiException.notFound("Analysis"));
    }

    public static final int PAGE_SIZE = 20;

    /** The user's analyses, newest first, optionally for one instrument. */
    public Paged<AnalysisDto> list(UUID userId, String symbol, int page) {
        String sym = symbol == null || symbol.isBlank() ? null : symbol.trim().toUpperCase();
        long total = jdbc.queryForObject("SELECT count(*) FROM analyses WHERE user_id = ? AND (?::text IS NULL OR symbol = ?)",
            Long.class, userId, sym, sym);
        List<AnalysisDto> items = jdbc.query("""
            SELECT * FROM analyses WHERE user_id = ? AND (?::text IS NULL OR symbol = ?)
            ORDER BY created_at DESC, id LIMIT ? OFFSET ?""",
            (rs, i) -> map(rs), userId, sym, sym, PAGE_SIZE, Paged.offset(page, PAGE_SIZE));
        return new Paged<>(total, Math.max(page, 0), PAGE_SIZE, items);
    }

    private AnalysisDto map(ResultSet rs) throws SQLException {
        int prec = instruments.require(rs.getString("symbol")).pricePrecision();
        Timestamp asOf = rs.getTimestamp("data_as_of");
        return new AnalysisDto(rs.getObject("id", UUID.class), rs.getString("symbol"), rs.getString("timeframe"),
            rs.getString("htf_timeframe"), rs.getString("status"), rs.getString("direction"),
            price(rs.getBigDecimal("entry"), prec), price(rs.getBigDecimal("stop_loss"), prec),
            price(rs.getBigDecimal("take_profit_1"), prec), price(rs.getBigDecimal("take_profit_2"), prec),
            price(rs.getBigDecimal("risk_reward"), 2), (Integer) rs.getObject("confluence_score"),
            json.readTree(rs.getString("facts")), json.readTree(rs.getString("interpretation")),
            rs.getString("interpretation_source"), rs.getString("llm_model"), rs.getString("engine_version"),
            rs.getString("prompt_version"), rs.getString("data_source"), asOf == null ? null : asOf.toInstant(),
            rs.getTimestamp("created_at").toInstant(), DISCLAIMER);
    }

    private static String price(BigDecimal v, int scale) {
        return v == null ? null : v.setScale(scale, RoundingMode.HALF_EVEN).toPlainString();
    }
}
