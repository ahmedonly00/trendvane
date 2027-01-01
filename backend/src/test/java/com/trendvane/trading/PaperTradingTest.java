package com.trendvane.trading;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import com.trendvane.marketdata.Candle;
import com.trendvane.marketdata.CandleSeries;
import com.trendvane.marketdata.DataStatus;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Quote;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class PaperTradingTest {

    @Autowired MockMvc mvc;
    @Autowired TradingService trading;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MarketDataService market;
    String auth;
    final AtomicReference<Quote> btc = new AtomicReference<>();

    @BeforeEach
    void setUp() throws Exception {
        setBtc("100.00", "100.10");
        when(market.quote(any())).thenReturn(Optional.empty());
        when(market.quote(eq("BTCUSD"))).thenAnswer(inv -> Optional.ofNullable(btc.get()));
        // flat hourly bars with range 2.0 -> ATR(14,H1) = 2.0
        Instant start = Instant.now().truncatedTo(ChronoUnit.HOURS).minus(60, ChronoUnit.HOURS);
        List<Candle> bars = new ArrayList<>();
        for (int i = 0; i < 60; i++) bars.add(new Candle(start.plus(i, ChronoUnit.HOURS), new BigDecimal("100"),
            new BigDecimal("101"), new BigDecimal("99"), new BigDecimal("100"), BigDecimal.ONE, true));
        when(market.series(any(), any(), anyInt())).thenAnswer(inv -> new CandleSeries(inv.getArgument(0), inv.getArgument(1),
            "BINANCE", Instant.now(), DataStatus.LIVE, null, bars));
        jdbc.update("UPDATE global_settings SET value = 'false' WHERE key = 'trading_halted'");
        auth = TestAuth.newUserBearer(mvc);
    }

    void setBtc(String bid, String ask) {
        btc.set(new Quote("BTCUSD", new BigDecimal(bid), new BigDecimal(ask), Instant.now(), "BINANCE"));
    }

    ResultActions order(String user, String key, String body) throws Exception {
        return mvc.perform(post("/api/v1/trading/orders").header("Authorization", user).header("Idempotency-Key", key)
            .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    static String body(String side, String vol, String sl, String tp) {
        return "{\"symbol\":\"BTCUSD\",\"side\":\"%s\",\"volume\":%s,\"stopLoss\":%s%s}".formatted(side, vol, sl, tp == null ? "" : ",\"takeProfit\":" + tp);
    }

    @Test
    void newAccountFillsAtAskAndClosesAtBidWithCorrectPnl() throws Exception {
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth))
            .andExpect(jsonPath("$.balance").value("10000.00")).andExpect(jsonPath("$.mode").value("SIMULATED"));
        String o = order(auth, "k1", body("BUY", "2", "98.00", "110.00")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("FILLED")).andExpect(jsonPath("$.fillPrice").value("100.10"))
            .andExpect(jsonPath("$.type").value("MARKET")).andExpect(jsonPath("$.commission").value("0.20")) // 0.1% of 2 x 100.10
            .andReturn().getResponse().getContentAsString();
        String pos = JsonPath.read(o, "$.positionId");
        setBtc("101.00", "101.10");
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", auth))
            .andExpect(jsonPath("$.items[0].unrealisedPnl").value("1.80")).andExpect(jsonPath("$.items[0].currentPrice").value("101.00"));
        mvc.perform(post("/api/v1/trading/positions/" + pos + "/close").header("Authorization", auth))
            .andExpect(jsonPath("$.realisedPnl").value("1.80")).andExpect(jsonPath("$.closeReason").value("MANUAL"))
            .andExpect(jsonPath("$.commission").value("0.20"));
        // 10,000 - 0.20 commission at the fill + 1.80 realised
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth)).andExpect(jsonPath("$.balance").value("10001.60"));
        mvc.perform(post("/api/v1/trading/positions/" + pos + "/close").header("Authorization", auth)).andExpect(status().isConflict());
    }

    @Test
    void idempotencyReturnsTheSameOrderAndRejectsReuseForAnotherOrder() throws Exception {
        String a = order(auth, "same", body("BUY", "1", "98.00", null)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        String b = order(auth, "same", body("BUY", "1.00", "98.0", null)).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<String>read(b, "$.id")).isEqualTo(JsonPath.read(a, "$.id"));
        order(auth, "same", body("BUY", "2", "98.00", null)).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("IDEMPOTENCY_CONFLICT"));
        mvc.perform(post("/api/v1/trading/orders").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content(body("BUY", "1", "98", null))).andExpect(status().isBadRequest());
    }

    @Test
    void parallelSubmissionsAreSerialised() throws Exception {
        var pool = Executors.newFixedThreadPool(10);
        List<Callable<Integer>> same = new ArrayList<>();
        for (int i = 0; i < 10; i++) same.add(() -> order(auth, "burst", body("BUY", "0.5", "98.00", null)).andReturn().getResponse().getStatus());
        assertThat(pool.invokeAll(same).stream().map(f -> { try { return f.get(); } catch (Exception e) { return -1; } }))
            .containsOnly(201);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE idempotency_key = 'burst'", Integer.class)).isEqualTo(1);

        // 8 different keys with distinct volumes: max open positions (5) must hold under concurrency
        List<Callable<Integer>> distinct = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            String vol = "0.0" + (i + 1);
            String key = "p" + i;
            distinct.add(() -> order(auth, key, body("BUY", vol, "98.00", null)).andReturn().getResponse().getStatus());
        }
        pool.invokeAll(distinct);
        pool.shutdown();
        String open = mvc.perform(get("/api/v1/trading/positions").header("Authorization", auth)).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<?>>read(open, "$.items")).hasSize(5);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders WHERE reject_code = 'RISK_MAX_POSITIONS'", Integer.class)).isGreaterThanOrEqualTo(4);
    }

    @Test
    void stalePricesAndMissingConversionAreRejectedNeverFilled() throws Exception {
        btc.set(new Quote("BTCUSD", new BigDecimal("100"), new BigDecimal("100.1"), Instant.now().minusSeconds(30), "BINANCE"));
        order(auth, "s1", body("BUY", "1", "98.00", null)).andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.code").value("RISK_STALE_PRICE")).andExpect(jsonPath("$.details.orderId").isString());
        // USDJPY has no fresh quote in this test: rejected, not approximated
        order(auth, "s2", "{\"symbol\":\"USDJPY\",\"side\":\"BUY\",\"volume\":0.1,\"stopLoss\":150}")
            .andExpect(status().isUnprocessableContent()).andExpect(jsonPath("$.code").value("RISK_STALE_PRICE"));
        assertThat(jdbc.queryForObject("SELECT count(*) FROM fills f JOIN orders o ON o.id = f.order_id WHERE o.idempotency_key IN ('s1','s2')", Integer.class)).isZero();
    }

    @Test
    void markingClosesAtStopAndTargetForBothSides() throws Exception {
        String longPos = JsonPath.read(order(auth, "m1", body("BUY", "1", "99.00", "102.00")).andReturn().getResponse().getContentAsString(), "$.positionId");
        String shortPos = JsonPath.read(order(auth, "m2", body("SELL", "2", "101.50", "98.00")).andReturn().getResponse().getContentAsString(), "$.positionId");
        setBtc("98.90", "99.00"); // long stop hit (bid 98.90 went through 99); short not yet at target (ask 99.00 > 98)
        trading.markAll();
        setBtc("97.80", "97.90"); // short target hit (ask <= 98)
        trading.markAll();
        String closed = mvc.perform(get("/api/v1/trading/positions?status=CLOSED").header("Authorization", auth)).andReturn().getResponse().getContentAsString();
        // long: the stop fills at the market after the gap, (98.90 - 100.10) x 1 = -1.20 ; short: at its target, (100.00 - 98.00) x 2 = +4.00
        assertThat(JsonPath.<List<String>>read(closed, "$.items[?(@.id=='" + longPos + "')].realisedPnl")).containsExactly("-1.20");
        assertThat(JsonPath.<List<String>>read(closed, "$.items[?(@.id=='" + longPos + "')].closePrice")).containsExactly("98.90");
        assertThat(JsonPath.<List<String>>read(closed, "$.items[?(@.id=='" + longPos + "')].closeReason")).containsExactly("STOP_LOSS");
        assertThat(JsonPath.<List<String>>read(closed, "$.items[?(@.id=='" + shortPos + "')].realisedPnl")).containsExactly("4.00");
        assertThat(JsonPath.<List<String>>read(closed, "$.items[?(@.id=='" + shortPos + "')].closeReason")).containsExactly("TAKE_PROFIT");
        // -1.20 + 4.00 realised, -0.10 and -0.20 commission
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth)).andExpect(jsonPath("$.balance").value("10002.50"));
        String acct = jdbc.queryForObject("SELECT account_id::text FROM positions WHERE id = ?::uuid", String.class, longPos);
        assertThat(trading.reconcile()).noneMatch(p -> p.startsWith(acct)); // other tests corrupt their own accounts on purpose
    }

    @Test
    void killSwitchClosesEverythingAndBlocksNewOrders() throws Exception {
        order(auth, "ks1", body("BUY", "1", "98.00", null)).andExpect(status().isCreated());
        mvc.perform(post("/api/v1/trading/kill-switch").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true,\"closePositions\":true}")).andExpect(jsonPath("$.closed").value(1));
        order(auth, "ks2", body("BUY", "1", "98.00", null)).andExpect(jsonPath("$.code").value("RISK_KILL_SWITCH"));
        mvc.perform(post("/api/v1/trading/kill-switch").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":false}"));
        order(auth, "ks3", body("BUY", "1.5", "98.00", null)).andExpect(status().isCreated());
    }

    @Test
    void adminHaltAndReconcilerAndOwnership() throws Exception {
        String pos = JsonPath.read(order(auth, "h0", body("BUY", "1", "98.00", null)).andReturn().getResponse().getContentAsString(), "$.positionId");
        String other = TestAuth.newUserBearer(mvc);
        mvc.perform(post("/api/v1/trading/positions/" + pos + "/close").header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(put("/api/v1/admin/trading-halt").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"halted\":true}")).andExpect(status().isForbidden());
        trading.setHalted(null, true);
        order(auth, "h1", body("BUY", "1", "98.00", null)).andExpect(jsonPath("$.code").value("RISK_TRADING_HALTED"));
        trading.setHalted(null, false);

        UUID acct = jdbc.queryForObject("SELECT account_id FROM positions WHERE id = ?::uuid", UUID.class, pos);
        jdbc.update("UPDATE paper_accounts SET balance = balance + 1 WHERE id = ?", acct); // corrupt it
        assertThat(trading.reconcile()).anyMatch(p -> p.startsWith(acct.toString()));
        order(auth, "h2", body("BUY", "1", "98.00", null)).andExpect(jsonPath("$.code").value("RISK_ACCOUNT_INVALID"));
    }

    @Test
    void positionSizeIsTheLargestVolumeTheRiskCheckAccepts() throws Exception {
        // 1% of 10,000 = 100 USD; ask 100.10, stop 70.10 -> 30 USD per lot + 0.10 commission -> 3.322 lots (BTC step 0.001)
        mvc.perform(get("/api/v1/trading/position-size").header("Authorization", auth)
                .param("symbol", "BTCUSD").param("side", "BUY").param("stopLoss", "70.10"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.volume").value("3.322")).andExpect(jsonPath("$.maxRiskUsd").value("100.00"))
            .andExpect(jsonPath("$.riskUsd").value("99.99")).andExpect(jsonPath("$.entry").value("100.10"))
            .andExpect(jsonPath("$.limitedBy").value("RISK"));
        // 3.323 lots: 99.69 + 0.33 commission = 100.02
        order(auth, "s1", body("BUY", "3.323", "70.10", null)).andExpect(jsonPath("$.code").value("RISK_MAX_RISK_EXCEEDED"));
        order(auth, "s2", body("BUY", "3.322", "70.10", null)).andExpect(jsonPath("$.status").value("FILLED"));

        mvc.perform(get("/api/v1/trading/position-size").header("Authorization", auth)
                .param("symbol", "BTCUSD").param("side", "BUY").param("stopLoss", "101.00"))
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RISK_INVALID_STOP"));
        mvc.perform(get("/api/v1/trading/position-size").header("Authorization", auth)
                .param("symbol", "BTCUSD").param("side", "BUY").param("stopLoss", "100.00")) // 0.10 from entry < 0.1 x ATR 2.0
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("RISK_INVALID_STOP"));
        mvc.perform(get("/api/v1/trading/position-size").header("Authorization", auth)
                .param("symbol", "BTCUSD").param("side", "BUY").param("stopLoss", "70.10").param("riskPct", "2"))
            .andExpect(status().isBadRequest()); // above the user's 1% limit
        mvc.perform(get("/api/v1/trading/position-size").header("Authorization", auth)
                .param("symbol", "BTCUSD").param("side", "BUY")) // no stopLoss
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("VALIDATION_FAILED"));
        btc.set(null);
        mvc.perform(get("/api/v1/trading/position-size").header("Authorization", auth)
                .param("symbol", "BTCUSD").param("side", "BUY").param("stopLoss", "70.10"))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("RISK_STALE_PRICE"));
    }

    @Test
    void resetNeedsNoOpenPositionsAndStartsAFreshAccount() throws Exception {
        String pos = JsonPath.read(order(auth, "r1", body("BUY", "1", "98.00", null)).andReturn().getResponse().getContentAsString(), "$.positionId");
        UUID oldAcct = jdbc.queryForObject("SELECT account_id FROM positions WHERE id = ?::uuid", UUID.class, pos);
        mvc.perform(post("/api/v1/trading/account/reset").header("Authorization", auth))
            .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("OPEN_POSITIONS"));
        setBtc("101.00", "101.10");
        mvc.perform(post("/api/v1/trading/positions/" + pos + "/close").header("Authorization", auth)).andExpect(status().isOk());
        // +0.90 realised, -0.10 commission
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth)).andExpect(jsonPath("$.balance").value("10000.80"));

        mvc.perform(post("/api/v1/trading/account/reset").header("Authorization", auth))
            .andExpect(status().isOk()).andExpect(jsonPath("$.balance").value("10000.00")).andExpect(jsonPath("$.openPositions").value(0));
        mvc.perform(get("/api/v1/trading/positions").param("status", "CLOSED").header("Authorization", auth)).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/v1/trading/orders").header("Authorization", auth)).andExpect(jsonPath("$.items.length()").value(1)); // order history is kept
        UUID newAcct = jdbc.queryForObject("SELECT id FROM paper_accounts WHERE status = 'ACTIVE' AND user_id = "
            + "(SELECT user_id FROM paper_accounts WHERE id = ?)", UUID.class, oldAcct);
        assertThat(newAcct).isNotEqualTo(oldAcct);
        assertThat(trading.reconcile()).noneMatch(p -> p.startsWith(oldAcct.toString()) || p.startsWith(newAcct.toString()));
        order(auth, "r2", body("BUY", "1", "98.00", null)).andExpect(jsonPath("$.status").value("FILLED"));

        // today's loss on the closed account still counts after the reset
        // (the daily loss is read from the ledger, which includes commissions)
        jdbc.update("UPDATE ledger_entries SET amount = -1000 WHERE position_id = ?::uuid AND type = 'REALISED_PNL'", pos);
        order(auth, "r3", body("BUY", "0.5", "98.00", null)).andExpect(jsonPath("$.code").value("RISK_DAILY_LOSS_LIMIT"));
    }

    @Test
    void parallelResetsBothSucceedAndLeaveOneActiveAccount() throws Exception {
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth));
        var pool = Executors.newFixedThreadPool(2);
        List<Callable<Integer>> resets = new ArrayList<>();
        for (int i = 0; i < 2; i++) resets.add(() -> mvc.perform(post("/api/v1/trading/account/reset").header("Authorization", auth))
            .andReturn().getResponse().getStatus());
        assertThat(pool.invokeAll(resets).stream().map(f -> { try { return f.get(); } catch (Exception e) { return -1; } }))
            .containsOnly(200);
        pool.shutdown();
        String user = JsonPath.read(mvc.perform(get("/api/v1/me").header("Authorization", auth)).andReturn().getResponse().getContentAsString(), "$.id");
        assertThat(jdbc.queryForObject("SELECT count(*) FROM paper_accounts WHERE user_id = ?::uuid AND status <> 'CLOSED'",
            Integer.class, user)).isEqualTo(1);
    }

    @Test
    void adminSeesUsersOthersDoNot() throws Exception {
        String admin = TestAuth.adminBearer(mvc);
        String newest = TestAuth.newUserBearer(mvc); // listed first (newest first)
        mvc.perform(get("/api/v1/admin/users").header("Authorization", newest)).andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/trading/account").header("Authorization", newest));
        mvc.perform(get("/api/v1/admin/users").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.users[0].balance").value("10000.00"))
            .andExpect(jsonPath("$.users[0].accountStatus").value("ACTIVE")).andExpect(jsonPath("$.users[0].role").value("USER"))
            .andExpect(jsonPath("$.users[0].passwordHash").doesNotExist()).andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.size").value(50));
        long total = JsonPath.<Number>read(mvc.perform(get("/api/v1/admin/users").header("Authorization", admin))
            .andReturn().getResponse().getContentAsString(), "$.total").longValue();
        assertThat(total).isEqualTo(jdbc.queryForObject("SELECT count(*) FROM users", Long.class));
        mvc.perform(get("/api/v1/admin/users").param("page", "100000").header("Authorization", admin))
            .andExpect(status().isOk()).andExpect(jsonPath("$.users.length()").value(0));
    }

    @Test
    void historyIsPagedAndClosedPositionsAreNewestClosedFirst() throws Exception {
        String a = JsonPath.read(order(auth, "pa", body("BUY", "1", "98.00", null)).andReturn().getResponse().getContentAsString(), "$.positionId");
        String b = JsonPath.read(order(auth, "pb", body("BUY", "2", "98.00", null)).andReturn().getResponse().getContentAsString(), "$.positionId");
        mvc.perform(post("/api/v1/trading/positions/" + b + "/close").header("Authorization", auth)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/trading/positions/" + a + "/close").header("Authorization", auth)).andExpect(status().isOk());
        // A was opened first but closed last, so a close-time order puts it first
        mvc.perform(get("/api/v1/trading/positions").param("status", "CLOSED").header("Authorization", auth))
            .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items[0].id").value(a)).andExpect(jsonPath("$.items[1].id").value(b));
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", auth)).andExpect(jsonPath("$.total").value(0));

        for (int i = 0; i < 21; i++) {
            order(auth, "rej" + i, body("BUY", "1", "101.00", null)).andExpect(jsonPath("$.code").value("RISK_INVALID_STOP"));
        }
        mvc.perform(get("/api/v1/trading/orders").header("Authorization", auth))
            .andExpect(jsonPath("$.total").value(23)).andExpect(jsonPath("$.items.length()").value(20))
            .andExpect(jsonPath("$.items[0].status").value("RISK_REJECTED"));
        mvc.perform(get("/api/v1/trading/orders").param("page", "1").header("Authorization", auth))
            .andExpect(jsonPath("$.items.length()").value(3)).andExpect(jsonPath("$.items[2].status").value("FILLED"));
    }

    @Test
    void riskProfileIsValidated() throws Exception {
        mvc.perform(put("/api/v1/trading/risk-profile").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"maxRiskPctPerTrade\":9,\"maxLot\":5,\"maxOpenPositions\":5,\"maxExposurePctPerInstrument\":10,\"maxDailyLossPct\":5}"))
            .andExpect(status().isBadRequest());
        mvc.perform(put("/api/v1/trading/risk-profile").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"maxRiskPctPerTrade\":2,\"maxLot\":1,\"maxOpenPositions\":3,\"maxExposurePctPerInstrument\":20,\"maxDailyLossPct\":4}"))
            .andExpect(jsonPath("$.maxOpenPositions").value(3)).andExpect(jsonPath("$.killSwitch").value(false));
    }

    static String pending(String side, String type, String price, String vol, String sl) {
        return "{\"symbol\":\"BTCUSD\",\"side\":\"%s\",\"type\":\"%s\",\"price\":%s,\"volume\":%s,\"stopLoss\":%s}"
            .formatted(side, type, price, vol, sl);
    }

    String notificationTitles() throws Exception {
        return mvc.perform(get("/api/v1/notifications").header("Authorization", auth)).andReturn().getResponse().getContentAsString();
    }

    @Test
    void limitOrderWaitsForItsPriceThenFillsAtTheMarketAndTellsTheUser() throws Exception {
        String o = order(auth, "p1", pending("BUY", "LIMIT", "95.00", "1", "93.00")).andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("PENDING")).andExpect(jsonPath("$.type").value("LIMIT"))
            .andExpect(jsonPath("$.price").value("95.00")).andExpect(jsonPath("$.fillPrice").doesNotExist())
            .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(o, "$.id");
        assertThat(trading.triggerPending()).isZero();                   // ask 100.10: not there yet
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth)).andExpect(jsonPath("$.openPositions").value(0));
        setBtc("94.80", "94.90");                                        // the ask fell through 95
        assertThat(trading.triggerPending()).isEqualTo(1);
        assertThat(trading.triggerPending()).isZero();                   // once only
        String orders = mvc.perform(get("/api/v1/trading/orders").header("Authorization", auth)).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(orders, "$.items[?(@.id=='" + id + "')].status")).containsExactly("FILLED");
        assertThat(JsonPath.<List<String>>read(orders, "$.items[?(@.id=='" + id + "')].fillPrice")).containsExactly("94.90"); // no worse than 95
        assertThat(JsonPath.<List<String>>read(orders, "$.items[?(@.id=='" + id + "')].commission")).containsExactly("0.09");
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", auth)).andExpect(jsonPath("$.items[0].entryPrice").value("94.90"));
        assertThat(notificationTitles()).contains("Your BUY limit 1 BTCUSD filled at 94.90");
    }

    @Test
    void stopOrderFillsAtTheMarketAfterAGap() throws Exception {
        order(auth, "p2", pending("BUY", "STOP", "102.00", "1", "100.50")).andExpect(jsonPath("$.status").value("PENDING"));
        setBtc("103.00", "103.10");                                      // jumped over 102
        assertThat(trading.triggerPending()).isEqualTo(1);
        mvc.perform(get("/api/v1/trading/positions").header("Authorization", auth)).andExpect(jsonPath("$.items[0].entryPrice").value("103.10"));
    }

    @Test
    void aFillTheRiskChecksNowRefuseIsFinalAndTheUserIsTold() throws Exception {
        String id = JsonPath.read(order(auth, "p3", pending("SELL", "LIMIT", "105.00", "1", "107.00"))
            .andExpect(jsonPath("$.status").value("PENDING")).andReturn().getResponse().getContentAsString(), "$.id");
        setBtc("108.00", "108.10");                                      // gapped past the stop: selling now would start beyond it
        assertThat(trading.triggerPending()).isZero();
        String orders = mvc.perform(get("/api/v1/trading/orders").header("Authorization", auth)).andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(orders, "$.items[?(@.id=='" + id + "')].status")).containsExactly("RISK_REJECTED");
        assertThat(JsonPath.<List<String>>read(orders, "$.items[?(@.id=='" + id + "')].rejectCode")).containsExactly("RISK_INVALID_STOP");
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth)).andExpect(jsonPath("$.openPositions").value(0));
        assertThat(notificationTitles()).contains("Your SELL limit 1 BTCUSD was not filled");
    }

    @Test
    void pendingOrdersAreValidatedCancelledAndCapped() throws Exception {
        order(auth, "v1", pending("BUY", "LIMIT", "101.00", "1", "99.00")).andExpect(status().isUnprocessableContent())
            .andExpect(jsonPath("$.code").value("RISK_INVALID_PRICE"));
        order(auth, "v2", "{\"symbol\":\"BTCUSD\",\"side\":\"BUY\",\"type\":\"LIMIT\",\"volume\":1,\"stopLoss\":93}")
            .andExpect(status().isBadRequest());                          // no price
        order(auth, "v3", "{\"symbol\":\"BTCUSD\",\"side\":\"BUY\",\"price\":95,\"volume\":1,\"stopLoss\":93}")
            .andExpect(status().isBadRequest());                          // a market order takes no price
        order(auth, "v4", pending("BUY", "TRAILING", "95.00", "1", "93.00")).andExpect(status().isBadRequest());

        String id = JsonPath.read(order(auth, "c1", pending("BUY", "LIMIT", "95.00", "1", "93.00")).andReturn().getResponse().getContentAsString(), "$.id");
        String other = TestAuth.newUserBearer(mvc);
        mvc.perform(post("/api/v1/trading/orders/" + id + "/cancel").header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/trading/orders/" + id + "/cancel").header("Authorization", auth)).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/v1/trading/orders/" + id + "/cancel").header("Authorization", auth)).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("ORDER_NOT_PENDING"));
        setBtc("94.80", "94.90");
        trading.triggerPending();
        mvc.perform(get("/api/v1/trading/account").header("Authorization", auth)).andExpect(jsonPath("$.openPositions").value(0));

        setBtc("100.00", "100.10");
        for (int i = 1; i <= TradingService.MAX_PENDING_ORDERS; i++) {   // volumes differ so none looks like a duplicate
            order(auth, "cap" + i, pending("BUY", "LIMIT", "95.00", "0.0" + (i < 10 ? "0" : "") + i, "93.00")).andExpect(status().isCreated());
        }
        order(auth, "cap21", pending("BUY", "LIMIT", "95.00", "0.5", "93.00")).andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("TOO_MANY_PENDING_ORDERS"));
        // the kill switch cancels them all
        mvc.perform(post("/api/v1/trading/kill-switch").header("Authorization", auth).contentType(MediaType.APPLICATION_JSON)
            .content("{\"enabled\":true,\"closePositions\":true}")).andExpect(status().isOk());
        assertThat(jdbc.queryForObject("SELECT count(*) FROM orders o JOIN paper_accounts a ON a.id = o.account_id "
            + "WHERE o.status = 'PENDING' AND a.user_id = (SELECT user_id FROM orders WHERE id = ?::uuid)", Integer.class, id)).isZero();
    }
}
