package com.trendvane.trading;

import com.trendvane.audit.AuditService;
import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.MarketHours;
import com.trendvane.marketdata.Quote;
import com.trendvane.marketdata.Timeframe;
import com.trendvane.notification.NotificationService;
import com.trendvane.shared.Paged;
import com.trendvane.shared.ApiException;
import com.trendvane.technical.Indicators;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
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
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/** Simulated (paper) execution only. There is deliberately no broker or live code path. */
@Service
public class TradingService {

    public static final String MODE = "SIMULATED";
    static final BigDecimal STARTING_BALANCE = new BigDecimal("10000.00");
    static final int MAX_PENDING_ORDERS = 20;
    private static final Logger log = LoggerFactory.getLogger(TradingService.class);

    /** type MARKET fills now; LIMIT and STOP wait for price (required for them, absent for MARKET). */
    public record OrderRequest(String symbol, String side, String type, BigDecimal price, BigDecimal volume, BigDecimal stopLoss,
                               BigDecimal takeProfit, UUID analysisId) {
    }

    public record OrderDto(UUID id, String symbol, String side, String type, String price, String volume, String stopLoss,
                           String takeProfit, String status, String rejectCode, String rejectDetail, String fillPrice,
                           String commission, UUID positionId, String source, UUID analysisId, Instant createdAt,
                           Instant resolvedAt, String mode) {
    }

    public record PositionDto(UUID id, String symbol, String side, String volume, String entryPrice, String stopLoss,
                              String takeProfit, String status, String currentPrice, String unrealisedPnl, boolean priceStale,
                              String closePrice, String closeReason, String realisedPnl, String commission, Instant openedAt,
                              Instant closedAt) {
    }

    public record AccountDto(UUID id, String currency, String startingBalance, String balance, String equity,
                             String unrealisedPnl, int openPositions, boolean priceStale, String status, boolean killSwitch,
                             boolean tradingHalted, String mode) {
    }

    record OpenPos(UUID id, UUID accountId, String symbol, String side, BigDecimal volume, BigDecimal entry,
                   BigDecimal stopLoss, BigDecimal takeProfit, BigDecimal commission) {
        boolean buy() {
            return side.equals("BUY");
        }
    }

    private final JdbcTemplate jdbc;
    private final MarketDataService market;
    private final InstrumentService instruments;
    private final AuditService audit;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final MarketHours hours;
    private final NotificationService notifications;

    TradingService(JdbcTemplate jdbc, MarketDataService market, InstrumentService instruments, AuditService audit,
                   ObjectMapper json, TransactionTemplate tx, MarketHours hours, NotificationService notifications) {
        this.jdbc = jdbc;
        this.market = market;
        this.instruments = instruments;
        this.audit = audit;
        this.json = json;
        this.tx = tx;
        this.hours = hours;
        this.notifications = notifications;
    }

    // ------------------------------------------------------------------ account

    @Transactional
    public UUID ensureAccount(UUID userId) {
        jdbc.update("INSERT INTO risk_profiles (user_id) VALUES (?) ON CONFLICT DO NOTHING", userId);
        UUID id = UUID.randomUUID();
        int created = jdbc.update("""
            INSERT INTO paper_accounts (id, user_id, starting_balance, balance, status) VALUES (?,?,?,?, 'ACTIVE')
            ON CONFLICT (user_id) WHERE status <> 'CLOSED' DO NOTHING""", id, userId, STARTING_BALANCE, STARTING_BALANCE);
        if (created == 1) {
            jdbc.update("INSERT INTO ledger_entries (account_id, type, amount) VALUES (?, 'DEPOSIT', ?)", id, STARTING_BALANCE);
            audit.record(userId, "PAPER_ACCOUNT_CREATED", "paper_account", id, Map.of("balance", STARTING_BALANCE));
            return id;
        }
        return jdbc.queryForObject("SELECT id FROM paper_accounts WHERE user_id = ? AND status <> 'CLOSED'", UUID.class, userId);
    }

    @Transactional
    public AccountDto account(UUID userId) {
        UUID id = ensureAccount(userId);
        Map<String, Object> a = jdbc.queryForMap("SELECT * FROM paper_accounts WHERE id = ?", id);
        BigDecimal balance = (BigDecimal) a.get("balance");
        List<OpenPos> open = openPositions(id);
        Optional<BigDecimal> unrealised = unrealised(open);
        RiskProfile p = riskProfile(userId);
        return new AccountDto(id, (String) a.get("currency"), money((BigDecimal) a.get("starting_balance")), money(balance),
            unrealised.map(u -> money(balance.add(u))).orElse(null), unrealised.map(TradingService::money).orElse(null),
            open.size(), unrealised.isEmpty(), (String) a.get("status"), p.killSwitch(), halted(), MODE);
    }

    /** Closes the current paper account and opens a fresh one; history stays with the closed account. */
    @Transactional
    public AccountDto resetAccount(UUID userId) {
        UUID id = ensureAccount(userId);
        String status = jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, id);
        if ("CLOSED".equals(status)) return account(userId); // a concurrent reset got here first
        if (!"ACTIVE".equals(status)) {
            throw new ApiException(HttpStatus.CONFLICT, "ACCOUNT_NOT_ACTIVE", "The account is " + status + " pending review and cannot be reset.");
        }
        if (!openPositions(id).isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "OPEN_POSITIONS", "Close your open positions before resetting the account.");
        }
        BigDecimal balance = jdbc.queryForObject("SELECT balance FROM paper_accounts WHERE id = ?", BigDecimal.class, id);
        cancelPending(id, "Cancelled when the account was reset.");
        jdbc.update("UPDATE paper_accounts SET status = 'CLOSED' WHERE id = ?", id);
        audit.record(userId, "PAPER_ACCOUNT_RESET", "paper_account", id, Map.of("closingBalance", balance));
        return account(userId);
    }

    /** Volume for a given stop and risk %, from the same quote, equity and conversion the risk engine uses. */
    @Transactional
    public RiskEngine.Size positionSize(UUID userId, String symbol, String side, BigDecimal price, BigDecimal stopLoss, BigDecimal riskPct) {
        Instrument inst = instruments.require(symbol);
        String s = side == null ? "" : side.toUpperCase();
        if (!s.equals("BUY") && !s.equals("SELL")) throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "side must be BUY or SELL");
        RiskProfile profile = riskProfile(userId);
        BigDecimal pct = riskPct == null ? profile.maxRiskPctPerTrade() : riskPct;
        if (pct.signum() <= 0 || pct.compareTo(profile.maxRiskPctPerTrade()) > 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                "Risk must be above 0 and at most your limit of " + profile.maxRiskPctPerTrade().stripTrailingZeros().toPlainString() + "%.");
        }
        UUID accountId = ensureAccount(userId);
        BigDecimal balance = jdbc.queryForObject("SELECT balance FROM paper_accounts WHERE id = ?", BigDecimal.class, accountId);
        List<OpenPos> open = openPositions(accountId);
        Optional<BigDecimal> unrealised = unrealised(open);
        Quote q = market.quote(inst.symbol()).filter(x -> x.isFresh(RiskEngine.maxQuoteAge(inst), Instant.now())).orElse(null);
        Optional<BigDecimal> conv = quoteToUsd(inst);
        if (q == null || conv.isEmpty() || unrealised.isEmpty()) {
            throw new ApiException(HttpStatus.CONFLICT, "RISK_STALE_PRICE", "No fresh price available, so a size cannot be calculated.");
        }
        Double atr = atrH1(inst.symbol());
        if (atr == null || atr.isNaN()) throw new ApiException(HttpStatus.CONFLICT, "RISK_STALE_PRICE", "Volatility (ATR H1) unavailable.");
        BigDecimal entry = price != null ? price : s.equals("BUY") ? q.ask() : q.bid();
        BigDecimal stopDist = s.equals("BUY") ? entry.subtract(stopLoss) : stopLoss.subtract(entry);
        // same minimum stop as RiskEngine.evaluate, so a size is never offered for a stop the order would reject
        if (stopDist.signum() > 0 && stopDist.compareTo(BigDecimal.valueOf(0.1 * atr)) < 0) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "RISK_INVALID_STOP", "Stop loss is closer than 0.1 x ATR(14, H1) to entry.");
        }
        return RiskEngine.size(inst, s.equals("BUY"), q, price, stopLoss, conv.get(), balance.add(unrealised.get()), pct, profile,
                existingNotional(open, inst))
            .orElseThrow(() -> new ApiException(HttpStatus.BAD_REQUEST, "RISK_INVALID_STOP", "Stop loss must be on the losing side of the entry price."));
    }

    public record AdminUser(String email, String displayName, String role, Instant createdAt, String balance, int openPositions,
                            String accountStatus) {
    }

    public record AdminUsers(long total, int page, int size, List<AdminUser> users) {
    }

    public static final int ADMIN_PAGE_SIZE = 50;

    public AdminUsers adminUsers(int page) {
        int p = Math.max(page, 0);
        long total = jdbc.queryForObject("SELECT count(*) FROM users", Long.class);
        return new AdminUsers(total, p, ADMIN_PAGE_SIZE, jdbc.query("""
            SELECT u.email, u.display_name, u.role, u.created_at, a.balance, a.status AS account_status,
              (SELECT count(*) FROM positions p WHERE p.account_id = a.id AND p.status = 'OPEN') AS open_positions
            FROM users u LEFT JOIN paper_accounts a ON a.user_id = u.id AND a.status <> 'CLOSED'
            ORDER BY u.created_at DESC, u.id LIMIT ? OFFSET ?""", (rs, i) -> new AdminUser(rs.getString("email"), rs.getString("display_name"),
            rs.getString("role"), rs.getTimestamp("created_at").toInstant(),
            rs.getBigDecimal("balance") == null ? null : money(rs.getBigDecimal("balance")), rs.getInt("open_positions"),
            rs.getString("account_status")), ADMIN_PAGE_SIZE, (long) p * ADMIN_PAGE_SIZE));
    }

    // ------------------------------------------------------------------ orders

    @Transactional
    public OrderDto placeOrder(UUID userId, String idempotencyKey, OrderRequest req) {
        Instrument inst = instruments.require(req.symbol());
        String side = req.side() == null ? "" : req.side().toUpperCase();
        if (!side.equals("BUY") && !side.equals("SELL")) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "side must be BUY or SELL");
        }
        String type = req.type() == null ? "MARKET" : req.type().toUpperCase();
        if (!List.of("MARKET", "LIMIT", "STOP").contains(type)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "type must be MARKET, LIMIT or STOP");
        }
        if (type.equals("MARKET") != (req.price() == null)) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED",
                type.equals("MARKET") ? "A market order takes no price." : "A " + type.toLowerCase() + " order needs a price.");
        }
        if (req.analysisId() != null && jdbc.queryForObject("SELECT count(*) FROM analyses WHERE id = ? AND user_id = ?",
            Integer.class, req.analysisId(), userId) == 0) {
            throw ApiException.notFound("Analysis");
        }
        String hash = requestHash(inst.symbol(), side, type, req);
        Optional<OrderDto> prior = byKey(userId, idempotencyKey, hash);
        if (prior.isPresent()) return prior.get();

        UUID accountId = ensureAccount(userId);
        // Serialise all order decisions per account so limits hold under concurrency.
        String status = jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, accountId);
        prior = byKey(userId, idempotencyKey, hash); // a concurrent request with the same key may have committed meanwhile
        if (prior.isPresent()) return prior.get();
        if (!type.equals("MARKET") && jdbc.queryForObject("SELECT count(*) FROM orders WHERE account_id = ? AND status = 'PENDING'",
            Integer.class, accountId) >= MAX_PENDING_ORDERS) {
            throw new ApiException(HttpStatus.CONFLICT, "TOO_MANY_PENDING_ORDERS",
                "You have " + MAX_PENDING_ORDERS + " pending orders, the most allowed. Cancel one first.");
        }

        RiskEngine.Intent intent = new RiskEngine.Intent(type, side, req.volume(), req.stopLoss(), req.takeProfit(), req.price());
        RiskEngine.Decision d = RiskEngine.evaluate(intent, context(userId, accountId, status, inst, side, req.volume(), idempotencyKey));

        UUID orderId = UUID.randomUUID();
        String stored = !d.approved() ? "RISK_REJECTED" : type.equals("MARKET") ? "FILLED" : "PENDING";
        jdbc.update("""
            INSERT INTO orders (id, account_id, user_id, idempotency_key, request_hash, source, analysis_id, symbol, side, type,
              price, volume, stop_loss, take_profit, status, reject_code, reject_detail, risk_snapshot, resolved_at)
            VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?, ?::jsonb, ?)""",
            orderId, accountId, userId, idempotencyKey, hash, req.analysisId() == null ? "MANUAL" : "ANALYSIS", req.analysisId(),
            inst.symbol(), side, type, req.price(), req.volume(), req.stopLoss(), req.takeProfit(), stored,
            d.code(), d.detail(), json.writeValueAsString(d.snapshot()), stored.equals("PENDING") ? null : Timestamp.from(Instant.now()));
        if (!d.approved()) {
            audit.record(userId, "ORDER_REJECTED", "order", orderId, Map.of("code", d.code(), "symbol", inst.symbol()));
        } else if (stored.equals("PENDING")) {
            audit.record(userId, "ORDER_PENDING", "order", orderId, Map.of("symbol", inst.symbol(), "side", side, "type", type,
                "price", req.price(), "volume", req.volume()));
        } else {
            fill(orderId, accountId, userId, inst, side, req.volume(), req.stopLoss(), req.takeProfit(), d);
        }
        return byKey(userId, idempotencyKey, hash).orElseThrow();
    }

    /** Books an approved fill at the decision's entry price: fill, position, and the commission as a ledger entry. */
    private UUID fill(UUID orderId, UUID accountId, UUID userId, Instrument inst, String side, BigDecimal volume,
                      BigDecimal stopLoss, BigDecimal takeProfit, RiskEngine.Decision d) {
        BigDecimal price = new BigDecimal((String) d.snapshot().get("entry"));
        BigDecimal spread = new BigDecimal((String) d.snapshot().get("ask")).subtract(new BigDecimal((String) d.snapshot().get("bid")));
        BigDecimal commission = new BigDecimal((String) d.snapshot().get("commissionUsd"));
        jdbc.update("INSERT INTO fills (id, order_id, price, volume, spread_applied, commission) VALUES (?,?,?,?,?,?)",
            UUID.randomUUID(), orderId, price, volume, spread, commission);
        UUID positionId = UUID.randomUUID();
        jdbc.update("""
            INSERT INTO positions (id, account_id, open_order_id, symbol, side, volume, entry_price, stop_loss, take_profit, status, commission)
            VALUES (?,?,?,?,?,?,?,?,?, 'OPEN', ?)""",
            positionId, accountId, orderId, inst.symbol(), side, volume, price, stopLoss, takeProfit, commission);
        if (commission.signum() != 0) {
            jdbc.update("INSERT INTO ledger_entries (account_id, type, amount, position_id) VALUES (?, 'COMMISSION', ?, ?)",
                accountId, commission.negate(), positionId);
            jdbc.update("UPDATE paper_accounts SET balance = balance - ? WHERE id = ?", commission, accountId);
        }
        audit.record(userId, "ORDER_FILLED", "order", orderId, Map.of("symbol", inst.symbol(), "side", side,
            "volume", volume, "price", price, "commission", commission, "positionId", positionId));
        return positionId;
    }

    /** Cancels a pending order of the user. */
    @Transactional
    public OrderDto cancelOrder(UUID userId, UUID orderId) {
        UUID accountId = ensureAccount(userId);
        jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, accountId);
        List<Map<String, Object>> rows = jdbc.queryForList("SELECT status FROM orders WHERE id = ? AND user_id = ?", orderId, userId);
        if (rows.isEmpty()) throw ApiException.notFound("Order");
        if (jdbc.update("UPDATE orders SET status = 'CANCELLED', resolved_at = now() WHERE id = ? AND status = 'PENDING'", orderId) == 0) {
            throw new ApiException(HttpStatus.CONFLICT, "ORDER_NOT_PENDING", "The order is " + rows.getFirst().get("status") + ", not pending.");
        }
        audit.record(userId, "ORDER_CANCELLED", "order", orderId, Map.of());
        return order(orderId);
    }

    private int cancelPending(UUID accountId, String why) {
        return jdbc.update("UPDATE orders SET status = 'CANCELLED', reject_detail = ?, resolved_at = now() WHERE account_id = ? AND status = 'PENDING'",
            why, accountId);
    }

    /**
     * Called by the marking job: fills each pending order whose price the market has reached, at the current bid or ask
     * (a stop can fill worse than its price after a gap; a limit never fills worse than its price). The fill goes
     * through the same risk checks as any order, with the market as it is now; a refusal is final and the user is told.
     */
    public int triggerPending() {
        int filled = 0;
        for (Map<String, Object> o : jdbc.queryForList("SELECT * FROM orders WHERE status = 'PENDING' ORDER BY created_at")) {
            Instrument inst = instruments.require((String) o.get("symbol"));
            if (!hours.isOpen(inst)) continue;
            Optional<Quote> q = market.quote(inst.symbol()).filter(x -> x.isFresh(RiskEngine.maxQuoteAge(inst), Instant.now()));
            if (q.isEmpty() || !reached(o, q.get())) continue;
            Boolean ok = tx.execute(s -> trigger(o, inst));
            if (Boolean.TRUE.equals(ok)) filled++;
        }
        return filled;
    }

    private static boolean reached(Map<String, Object> o, Quote q) {
        boolean buy = "BUY".equals(o.get("side"));
        BigDecimal market = buy ? q.ask() : q.bid();
        int cmp = market.compareTo((BigDecimal) o.get("price"));
        boolean below = buy == "LIMIT".equals(o.get("type")); // buy limit and sell stop wait below the market
        return below ? cmp <= 0 : cmp >= 0;
    }

    private boolean trigger(Map<String, Object> o, Instrument inst) {
        UUID orderId = (UUID) o.get("id");
        UUID accountId = (UUID) o.get("account_id");
        UUID userId = (UUID) o.get("user_id");
        String status = jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, accountId);
        if (!"PENDING".equals(jdbc.queryForObject("SELECT status FROM orders WHERE id = ?", String.class, orderId))) return false;
        String side = (String) o.get("side");
        BigDecimal volume = (BigDecimal) o.get("volume");
        RiskEngine.Context c = context(userId, accountId, status, inst, side, volume, null);
        if (c.quote() == null || !reached(o, c.quote())) return false; // moved back since the check: keep waiting
        RiskEngine.Intent intent = new RiskEngine.Intent("MARKET", side, volume, (BigDecimal) o.get("stop_loss"),
            (BigDecimal) o.get("take_profit"), null);
        RiskEngine.Decision d = RiskEngine.evaluate(intent, c);
        String what = side + " " + ((String) o.get("type")).toLowerCase() + " " + lots(volume) + " " + inst.symbol();
        if (!d.approved()) {
            jdbc.update("""
                UPDATE orders SET status = 'RISK_REJECTED', reject_code = ?, reject_detail = ?, risk_snapshot = ?::jsonb, resolved_at = now()
                WHERE id = ?""", d.code(), d.detail(), json.writeValueAsString(d.snapshot()), orderId);
            audit.record(null, "ORDER_REJECTED", "order", orderId, Map.of("code", d.code(), "symbol", inst.symbol()));
            notifications.notify(userId, "ORDER", "Your " + what + " was not filled", d.detail() + " (simulated)", "/trading");
            return false;
        }
        jdbc.update("UPDATE orders SET status = 'FILLED', risk_snapshot = ?::jsonb, resolved_at = now() WHERE id = ?",
            json.writeValueAsString(d.snapshot()), orderId);
        fill(orderId, accountId, userId, inst, side, volume, (BigDecimal) o.get("stop_loss"), (BigDecimal) o.get("take_profit"), d);
        notifications.notify(userId, "ORDER", "Your " + what + " filled at " + px(new BigDecimal((String) d.snapshot().get("entry")),
            inst.pricePrecision()), "Simulated fill. Stop loss " + px((BigDecimal) o.get("stop_loss"), inst.pricePrecision()) + ".", "/trading");
        return true;
    }

    /** key: the order's Idempotency-Key, to look for an identical order seconds ago; null skips that check (triggered orders). */
    private RiskEngine.Context context(UUID userId, UUID accountId, String status, Instrument inst, String side, BigDecimal volume,
                                      String key) {
        RiskProfile profile = riskProfile(userId);
        Quote quote = market.quote(inst.symbol()).orElse(null);
        BigDecimal balance = jdbc.queryForObject("SELECT balance FROM paper_accounts WHERE id = ?", BigDecimal.class, accountId);
        List<OpenPos> open = openPositions(accountId);
        Optional<BigDecimal> unrealised = unrealised(open);
        BigDecimal equity = unrealised.map(balance::add).orElse(null);
        BigDecimal existing = existingNotional(open, inst);
        BigDecimal realisedToday = jdbc.queryForObject("""
            SELECT coalesce(sum(l.amount), 0) FROM ledger_entries l
              JOIN paper_accounts a ON a.id = l.account_id JOIN users u ON u.id = a.user_id
            WHERE a.user_id = ? AND l.type IN ('REALISED_PNL', 'COMMISSION')
              AND l.created_at >= (date_trunc('day', now() AT TIME ZONE u.timezone) AT TIME ZONE u.timezone)""",
            BigDecimal.class, userId); // per user, so a reset does not clear today's loss; commissions count as losses
        boolean duplicate = key != null && jdbc.queryForObject("""
            SELECT count(*) FROM orders WHERE account_id = ? AND symbol = ? AND side = ? AND volume = ? AND status IN ('FILLED', 'PENDING')
              AND idempotency_key <> ? AND created_at > now() - interval '3 seconds'""",
            Integer.class, accountId, inst.symbol(), side, volume, key) > 0;
        return new RiskEngine.Context(halted(), profile.killSwitch(), status, inst, quote, atrH1(inst.symbol()),
            quoteToUsd(inst).orElse(null), equity, profile, open.size(), existing,
            realisedToday.add(unrealised.orElse(BigDecimal.ZERO)), duplicate, Instant.now(), hours.closure(inst).orElse(null));
    }

    private OrderDto order(UUID orderId) {
        return orderDto(jdbc.queryForMap("""
            SELECT o.*, f.price AS fill_price, f.commission AS fill_commission, p.id AS position_id FROM orders o
            LEFT JOIN fills f ON f.order_id = o.id LEFT JOIN positions p ON p.open_order_id = o.id WHERE o.id = ?""", orderId));
    }

    private Optional<OrderDto> byKey(UUID userId, String key, String hash) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
            SELECT o.*, f.price AS fill_price, f.commission AS fill_commission, p.id AS position_id FROM orders o
            LEFT JOIN fills f ON f.order_id = o.id LEFT JOIN positions p ON p.open_order_id = o.id
            WHERE o.user_id = ? AND o.idempotency_key = ?""", userId, key);
        if (rows.isEmpty()) return Optional.empty();
        if (!rows.getFirst().get("request_hash").equals(hash)) {
            throw new ApiException(HttpStatus.CONFLICT, "IDEMPOTENCY_CONFLICT",
                "This Idempotency-Key was already used for a different order.");
        }
        return Optional.of(orderDto(rows.getFirst()));
    }

    public static final int PAGE_SIZE = 20;

    /** Every order of the user, across account resets, newest first. */
    public Paged<OrderDto> orders(UUID userId, int page) {
        long total = jdbc.queryForObject("SELECT count(*) FROM orders WHERE user_id = ?", Long.class, userId);
        List<OrderDto> items = jdbc.queryForList("""
            SELECT o.*, f.price AS fill_price, f.commission AS fill_commission, p.id AS position_id FROM orders o
            LEFT JOIN fills f ON f.order_id = o.id LEFT JOIN positions p ON p.open_order_id = o.id
            WHERE o.user_id = ? ORDER BY o.created_at DESC, o.id LIMIT ? OFFSET ?""",
            userId, PAGE_SIZE, Paged.offset(page, PAGE_SIZE)).stream().map(this::orderDto).toList();
        return new Paged<>(total, Math.max(page, 0), PAGE_SIZE, items);
    }

    private OrderDto orderDto(Map<String, Object> r) {
        int prec = instruments.require((String) r.get("symbol")).pricePrecision();
        Timestamp resolved = (Timestamp) r.get("resolved_at");
        return new OrderDto((UUID) r.get("id"), (String) r.get("symbol"), (String) r.get("side"), (String) r.get("type"),
            px((BigDecimal) r.get("price"), prec), lots((BigDecimal) r.get("volume")),
            px((BigDecimal) r.get("stop_loss"), prec), px((BigDecimal) r.get("take_profit"), prec), (String) r.get("status"),
            (String) r.get("reject_code"), (String) r.get("reject_detail"), px((BigDecimal) r.get("fill_price"), prec),
            r.get("fill_commission") == null ? null : money((BigDecimal) r.get("fill_commission")),
            (UUID) r.get("position_id"), (String) r.get("source"), (UUID) r.get("analysis_id"),
            ((Timestamp) r.get("created_at")).toInstant(), resolved == null ? null : resolved.toInstant(), MODE);
    }

    // ------------------------------------------------------------------ positions

    /** Positions of the current account: open ones newest-opened first, closed ones newest-closed first. */
    @Transactional
    public Paged<PositionDto> positions(UUID userId, String status, int page) {
        UUID accountId = ensureAccount(userId);
        boolean closed = "CLOSED".equalsIgnoreCase(status);
        String st = closed ? "CLOSED" : "OPEN";
        long total = jdbc.queryForObject("SELECT count(*) FROM positions WHERE account_id = ? AND status = ?", Long.class, accountId, st);
        List<PositionDto> items = jdbc.queryForList("SELECT * FROM positions WHERE account_id = ? AND status = ? ORDER BY "
                + (closed ? "closed_at" : "opened_at") + " DESC, id LIMIT ? OFFSET ?",
            accountId, st, PAGE_SIZE, Paged.offset(page, PAGE_SIZE)).stream().map(this::positionDto).toList();
        return new Paged<>(total, Math.max(page, 0), PAGE_SIZE, items);
    }

    private PositionDto positionDto(Map<String, Object> r) {
        Instrument inst = instruments.require((String) r.get("symbol"));
        int prec = inst.pricePrecision();
        boolean open = "OPEN".equals(r.get("status"));
        String current = null, unrealised = null;
        boolean stale = false;
        if (open) {
            OpenPos p = openPos(r);
            Optional<BigDecimal> mark = markPrice(p, inst);
            Optional<BigDecimal> conv = quoteToUsd(inst);
            stale = mark.isEmpty() || conv.isEmpty();
            if (!stale) {
                current = px(mark.get(), prec);
                unrealised = money(pnl(p, mark.get(), inst, conv.get()));
            }
        }
        Timestamp closed = (Timestamp) r.get("closed_at");
        return new PositionDto((UUID) r.get("id"), inst.symbol(), (String) r.get("side"), lots((BigDecimal) r.get("volume")),
            px((BigDecimal) r.get("entry_price"), prec), px((BigDecimal) r.get("stop_loss"), prec),
            px((BigDecimal) r.get("take_profit"), prec), (String) r.get("status"), current, unrealised, stale,
            px((BigDecimal) r.get("close_price"), prec), (String) r.get("close_reason"),
            r.get("realised_pnl") == null ? null : money((BigDecimal) r.get("realised_pnl")), money((BigDecimal) r.get("commission")),
            ((Timestamp) r.get("opened_at")).toInstant(), closed == null ? null : closed.toInstant());
    }

    @Transactional
    public PositionDto closePosition(UUID userId, UUID positionId) {
        UUID accountId = ensureAccount(userId);
        jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, accountId);
        Map<String, Object> r = jdbc.queryForList("SELECT * FROM positions WHERE id = ? AND account_id = ?", positionId, accountId)
            .stream().findFirst().orElseThrow(() -> ApiException.notFound("Position"));
        if (!"OPEN".equals(r.get("status"))) {
            throw new ApiException(HttpStatus.CONFLICT, "POSITION_CLOSED", "Position is already closed.");
        }
        OpenPos p = openPos(r);
        Instrument inst = instruments.require(p.symbol());
        Optional<MarketHours.Closure> closed = hours.closure(inst);
        if (closed.isPresent()) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "RISK_MARKET_CLOSED", closed.get().message(inst.symbol()));
        }
        BigDecimal price = markPrice(p, inst).orElseThrow(() -> new ApiException(HttpStatus.UNPROCESSABLE_CONTENT,
            "RISK_STALE_PRICE", "No fresh price available; the position was not closed."));
        if (!close(p, price, "MANUAL", userId)) throw new ApiException(HttpStatus.CONFLICT, "POSITION_CLOSED", "Position is already closed.");
        // read it by id: searching a page of recent positions could miss an old one after it was already closed
        return positionDto(jdbc.queryForMap("SELECT * FROM positions WHERE id = ?", positionId));
    }

    /** Books the close exactly once (the conditional UPDATE guards against a concurrent close). */
    private boolean close(OpenPos p, BigDecimal price, String reason, UUID actor) {
        Instrument inst = instruments.require(p.symbol());
        BigDecimal conv = quoteToUsd(inst).orElse(null);
        if (conv == null) return false;
        BigDecimal pnl = pnl(p, price, inst, conv);
        int n = jdbc.update("""
            UPDATE positions SET status = 'CLOSED', close_price = ?, close_reason = ?, realised_pnl = ?, closed_at = now()
            WHERE id = ? AND status = 'OPEN'""", price, reason, pnl, p.id());
        if (n == 0) return false;
        if (pnl.signum() != 0) {
            jdbc.update("INSERT INTO ledger_entries (account_id, type, amount, position_id) VALUES (?, 'REALISED_PNL', ?, ?)",
                p.accountId(), pnl, p.id());
            jdbc.update("UPDATE paper_accounts SET balance = balance + ? WHERE id = ?", pnl, p.accountId());
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("reason", reason);
        data.put("price", price);
        data.put("pnl", pnl);
        audit.record(actor, "POSITION_CLOSED", "position", p.id(), data);
        return true;
    }

    /**
     * Called by the marking job: closes positions whose stop or target was touched by the current bid/ask. A stop fills
     * at the current price, which after a gap is worse than the stop; a target fills at its level (a limit never fills
     * worse, and better-than-target fills are not assumed).
     */
    public int markAll() {
        int closed = 0;
        List<Map<String, Object>> rows = jdbc.queryForList(
            "SELECT p.*, a.user_id FROM positions p JOIN paper_accounts a ON a.id = p.account_id WHERE p.status = 'OPEN'");
        for (Map<String, Object> r : rows) {
            OpenPos p = openPos(r);
            Instrument inst = instruments.require(p.symbol());
            if (!hours.isOpen(inst)) continue; // weekend or holiday: stops and targets wait for the market to open
            Optional<Quote> q = market.quote(p.symbol()).filter(x -> x.isFresh(RiskEngine.maxQuoteAge(inst), Instant.now()));
            if (q.isEmpty()) continue; // stale price: never close on a guess
            BigDecimal mark = p.buy() ? q.get().bid() : q.get().ask();
            String reason = null;
            BigDecimal level = null;
            if (p.buy() ? mark.compareTo(p.stopLoss()) <= 0 : mark.compareTo(p.stopLoss()) >= 0) {
                reason = "STOP_LOSS";
                level = mark; // at or through the stop: a gap fills at the market, not at the stop
            } else if (p.takeProfit() != null && (p.buy() ? mark.compareTo(p.takeProfit()) >= 0 : mark.compareTo(p.takeProfit()) <= 0)) {
                reason = "TAKE_PROFIT";
                level = p.takeProfit();
            }
            if (reason == null) continue;
            String why = reason;
            BigDecimal at = level;
            UUID userId = (UUID) r.get("user_id");
            Boolean ok = tx.execute(s -> {
                jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, p.accountId());
                if (!close(p, at, why, null)) return false;
                BigDecimal pnl = jdbc.queryForObject("SELECT realised_pnl FROM positions WHERE id = ?", BigDecimal.class, p.id());
                notifications.notify(userId, "POSITION", p.symbol() + (why.equals("STOP_LOSS") ? " stop loss hit" : " take profit hit"),
                    "Closed %s %s at %s. P&L %s USD (simulated).".formatted(p.side(), lots(p.volume()), px(at, inst.pricePrecision()),
                        money(pnl)), "/trading");
                return true;
            });
            if (Boolean.TRUE.equals(ok)) closed++;
        }
        return closed;
    }

    // ------------------------------------------------------------------ risk profile & kill switch

    public RiskProfile riskProfile(UUID userId) {
        jdbc.update("INSERT INTO risk_profiles (user_id) VALUES (?) ON CONFLICT DO NOTHING", userId);
        return jdbc.queryForObject("SELECT * FROM risk_profiles WHERE user_id = ?", (rs, i) -> new RiskProfile(
            rs.getBigDecimal("max_risk_pct_per_trade"), rs.getBigDecimal("max_lot"), rs.getInt("max_open_positions"),
            rs.getBigDecimal("max_exposure_pct_per_instrument"), rs.getBigDecimal("max_daily_loss_pct"),
            rs.getBoolean("kill_switch")), userId);
    }

    @Transactional
    public RiskProfile updateRiskProfile(UUID userId, RiskProfile p) {
        riskProfile(userId);
        jdbc.update("""
            UPDATE risk_profiles SET max_risk_pct_per_trade = ?, max_lot = ?, max_open_positions = ?,
              max_exposure_pct_per_instrument = ?, max_daily_loss_pct = ?, updated_at = now() WHERE user_id = ?""",
            p.maxRiskPctPerTrade(), p.maxLot(), p.maxOpenPositions(), p.maxExposurePctPerInstrument(), p.maxDailyLossPct(), userId);
        audit.record(userId, "RISK_PROFILE_UPDATED", "risk_profile", userId, Map.of("profile", p));
        return riskProfile(userId);
    }

    public record KillSwitchResult(boolean killSwitch, int closed, List<String> notClosed) {
    }

    @Transactional
    public KillSwitchResult killSwitch(UUID userId, boolean enabled, boolean closePositions) {
        UUID accountId = ensureAccount(userId);
        jdbc.queryForObject("SELECT status FROM paper_accounts WHERE id = ? FOR UPDATE", String.class, accountId);
        jdbc.update("UPDATE risk_profiles SET kill_switch = ?, updated_at = now() WHERE user_id = ?", enabled, userId);
        if (enabled) cancelPending(accountId, "Cancelled by the kill switch.");
        int closed = 0;
        List<String> notClosed = new ArrayList<>();
        if (enabled && closePositions) {
            for (OpenPos p : openPositions(accountId)) {
                Instrument inst = instruments.require(p.symbol());
                Optional<BigDecimal> price = hours.isOpen(inst) ? markPrice(p, inst) : Optional.empty();
                if (price.isPresent() && close(p, price.get(), "KILL_SWITCH", userId)) closed++;
                else notClosed.add(p.id().toString()); // no fresh price or market closed: left open and reported, never closed at a guess
            }
        }
        audit.record(userId, enabled ? "KILL_SWITCH_ON" : "KILL_SWITCH_OFF", "risk_profile", userId,
            Map.of("closed", closed, "notClosed", notClosed.size()));
        return new KillSwitchResult(enabled, closed, notClosed);
    }

    // ------------------------------------------------------------------ admin

    public boolean halted() {
        return Boolean.parseBoolean(jdbc.queryForObject("SELECT value::text FROM global_settings WHERE key = 'trading_halted'", String.class));
    }

    public void setHalted(UUID adminId, boolean halted) {
        jdbc.update("UPDATE global_settings SET value = ?::jsonb WHERE key = 'trading_halted'", String.valueOf(halted));
        audit.record(adminId, halted ? "TRADING_HALTED" : "TRADING_RESUMED", "global_settings", "trading_halted", Map.of());
    }

    /** Ledger invariants. Any mismatch freezes the account (read-only) until an admin investigates. */
    public List<String> reconcile() {
        List<String> problems = new ArrayList<>();
        problems.addAll(jdbc.queryForList("""
            SELECT a.id::text FROM paper_accounts a
            WHERE a.balance <> (SELECT coalesce(sum(amount), 0) FROM ledger_entries l WHERE l.account_id = a.id)""", String.class)
            .stream().map(id -> id + ": balance does not equal ledger sum").toList());
        problems.addAll(jdbc.queryForList("""
            SELECT o.account_id::text FROM orders o LEFT JOIN positions p ON p.open_order_id = o.id
            WHERE o.status = 'FILLED' AND p.id IS NULL""", String.class)
            .stream().map(id -> id + ": filled order without a position").toList());
        for (String p : problems) {
            String id = p.substring(0, 36);
            jdbc.update("UPDATE paper_accounts SET status = 'FROZEN' WHERE id = ?::uuid AND status = 'ACTIVE'", id);
            log.error("Reconciliation mismatch, account frozen: {}", p);
        }
        return problems;
    }

    // ------------------------------------------------------------------ helpers

    private List<OpenPos> openPositions(UUID accountId) {
        return jdbc.queryForList("SELECT * FROM positions WHERE account_id = ? AND status = 'OPEN'", accountId)
            .stream().map(TradingService::openPos).toList();
    }

    private static OpenPos openPos(Map<String, Object> r) {
        return new OpenPos((UUID) r.get("id"), (UUID) r.get("account_id"), (String) r.get("symbol"), (String) r.get("side"),
            (BigDecimal) r.get("volume"), (BigDecimal) r.get("entry_price"), (BigDecimal) r.get("stop_loss"),
            (BigDecimal) r.get("take_profit"), (BigDecimal) r.get("commission"));
    }

    /** Empty when any open position cannot be priced: equity is then unknown, and orders fail safe. */
    private Optional<BigDecimal> unrealised(List<OpenPos> open) {
        BigDecimal sum = BigDecimal.ZERO;
        for (OpenPos p : open) {
            Instrument inst = instruments.require(p.symbol());
            Optional<BigDecimal> mark = markPrice(p, inst);
            Optional<BigDecimal> conv = quoteToUsd(inst);
            if (mark.isEmpty() || conv.isEmpty()) return Optional.empty();
            sum = sum.add(pnl(p, mark.get(), inst, conv.get()));
        }
        return Optional.of(sum);
    }

    /** USD notional already open on this instrument, valued at entry. */
    private BigDecimal existingNotional(List<OpenPos> open, Instrument inst) {
        BigDecimal existing = BigDecimal.ZERO;
        for (OpenPos p : open) {
            if (!p.symbol().equals(inst.symbol())) continue;
            BigDecimal conv = quoteToUsd(inst).orElse(BigDecimal.ONE);
            existing = existing.add(p.entry().multiply(p.volume()).multiply(inst.contractSize()).multiply(conv));
        }
        return existing;
    }

    /** Price a position closes at now: bid for a long, ask for a short, only if fresh. */
    private Optional<BigDecimal> markPrice(OpenPos p, Instrument inst) {
        return market.quote(p.symbol()).filter(q -> q.isFresh(RiskEngine.maxQuoteAge(inst), Instant.now()))
            .map(q -> p.buy() ? q.bid() : q.ask());
    }

    static BigDecimal pnl(OpenPos p, BigDecimal price, Instrument inst, BigDecimal quoteToUsd) {
        BigDecimal diff = p.buy() ? price.subtract(p.entry()) : p.entry().subtract(price);
        return diff.multiply(p.volume()).multiply(inst.contractSize()).multiply(quoteToUsd).setScale(2, RoundingMode.HALF_EVEN);
    }

    /** USD value of one unit of the instrument's quote currency, from a live USDxxx quote. */
    Optional<BigDecimal> quoteToUsd(Instrument inst) {
        if (inst.quoteCurrency().equals("USD")) return Optional.of(BigDecimal.ONE);
        return instruments.find("USD" + inst.quoteCurrency()).flatMap(conv -> market.quote(conv.symbol())
            .filter(q -> q.isFresh(RiskEngine.maxQuoteAge(conv), Instant.now()))
            .map(q -> BigDecimal.ONE.divide(q.mid(), 10, RoundingMode.HALF_EVEN)));
    }

    private Double atrH1(String symbol) {
        try {
            var bars = market.series(symbol, Timeframe.H1, 60).completeCandles();
            if (bars.size() < 15) return null;
            return Indicators.last(Indicators.atr(Indicators.highs(bars), Indicators.lows(bars), Indicators.closes(bars), 14));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String requestHash(String symbol, String side, String type, OrderRequest r) {
        String canonical = String.join("|", symbol, side, plain(r.volume()), plain(r.stopLoss()), plain(r.takeProfit()),
            String.valueOf(r.analysisId()))
            + (type.equals("MARKET") ? "" : "|" + type + "|" + plain(r.price())); // market orders keep their earlier hashes
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(canonical.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String plain(BigDecimal v) {
        return v == null ? "-" : v.stripTrailingZeros().toPlainString();
    }

    static String money(BigDecimal v) {
        return v.setScale(2, RoundingMode.HALF_EVEN).toPlainString();
    }

    private static String px(BigDecimal v, int prec) {
        return v == null ? null : v.setScale(prec, RoundingMode.HALF_EVEN).toPlainString();
    }

    private static String lots(BigDecimal v) {
        return v.stripTrailingZeros().toPlainString();
    }
}
