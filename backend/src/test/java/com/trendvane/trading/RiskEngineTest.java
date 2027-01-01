package com.trendvane.trading;

import static org.assertj.core.api.Assertions.assertThat;

import com.trendvane.instrument.Instrument;
import com.trendvane.marketdata.MarketHours;
import com.trendvane.marketdata.Quote;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Test;

/** One case per rejection code, with boundary values. BTC: contract 1, min lot 0.01, max lot 10. */
class RiskEngineTest {

    static final Instrument BTC = new Instrument("BTCUSD", "CRYPTO", "Bitcoin", new BigDecimal("0.01"), 2, BigDecimal.ONE,
        new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("10"), "USD", "BINANCE", "BTCUSDT", true);
    static final RiskProfile DEFAULTS = new RiskProfile(new BigDecimal("1.0"), new BigDecimal("5"), 5, new BigDecimal("10"),
        new BigDecimal("5"), false);
    static final Instant NOW = Instant.now();
    // ask 100.10, ATR 2 -> min stop distance 0.2; equity 10,000 -> max risk 100 USD, max BTC notional 2,000 USD
    static final RiskEngine.Context OK = new RiskEngine.Context(false, false, "ACTIVE", BTC,
        new Quote("BTCUSD", new BigDecimal("100.00"), new BigDecimal("100.10"), NOW, "BINANCE"), 2.0, BigDecimal.ONE,
        new BigDecimal("10000"), DEFAULTS, 0, BigDecimal.ZERO, BigDecimal.ZERO, false, NOW, null);

    static RiskEngine.Intent buy(String vol, String sl, String tp) {
        return new RiskEngine.Intent("MARKET", "BUY", new BigDecimal(vol), new BigDecimal(sl), tp == null ? null : new BigDecimal(tp), null);
    }

    static String code(RiskEngine.Intent in, UnaryOperator<RiskEngine.Context> change) {
        return RiskEngine.evaluate(in, change.apply(OK)).code();
    }

    static RiskEngine.Context with(RiskEngine.Context c, boolean halted, boolean kill, String status, Quote q, Double atr,
                                   BigDecimal conv, int open, BigDecimal existing, BigDecimal today, boolean dup) {
        return new RiskEngine.Context(halted, kill, status, c.inst(), q, atr, conv, c.equity(), c.profile(), open, existing, today, dup, c.now(),
            c.marketClosure());
    }

    final RiskEngine.Intent good = buy("1", "99.00", "103.00");

    @Test
    void quoteAgeLimitFollowsTheFeedResolution() {
        Instrument eur = new Instrument("EURUSD", "FX", "Euro", new BigDecimal("0.0001"), 5, new BigDecimal("100000"),
            new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("50"), "USD", "TWELVEDATA", "EUR/USD", true);
        Instrument eurOanda = new Instrument("EURUSD", "FX", "Euro", eur.pipSize(), 5, eur.contractSize(),
            eur.minLot(), eur.lotStep(), eur.maxLot(), "USD", "OANDA", "EUR_USD", true);
        assertThat(RiskEngine.maxQuoteAge(BTC)).hasSeconds(10);
        assertThat(RiskEngine.maxQuoteAge(eur)).hasSeconds(90);
        assertThat(RiskEngine.maxQuoteAge(eurOanda)).hasSeconds(30);
    }

    @Test
    void sizeIsRoundedDownCappedAndRefusedWhenTooSmall() {
        Quote q = OK.quote(); // ask 100.10
        // stop 99.00 -> 1.10 risk per lot plus 0.10 commission (0.1% of 100.10); 100 USD -> 83 lots, capped at the profile's 5
        RiskEngine.Size capped = RiskEngine.size(BTC, true, q, null, new BigDecimal("99.00"), BigDecimal.ONE, new BigDecimal("10000"),
            new BigDecimal("1"), DEFAULTS, BigDecimal.ZERO).orElseThrow();
        assertThat(capped.volume()).isEqualTo("5");
        assertThat(capped.limitedBy()).isEqualTo("MAX_LOT");
        assertThat(capped.riskUsd()).isEqualTo("6.00");
        // stop 70.10 -> 30 per lot plus 0.10 commission; 100 USD -> 3.322.. rounded down to the 0.01 step
        assertThat(RiskEngine.size(BTC, true, q, null, new BigDecimal("70.10"), BigDecimal.ONE, new BigDecimal("10000"),
            new BigDecimal("1"), DEFAULTS, BigDecimal.ZERO).orElseThrow().volume()).isEqualTo("3.32");
        // exposure cap 10% x 2 leverage = 2,000 USD; with 1,990 already open only 0.09 lots (9.01 USD) still fit
        RiskEngine.Size exposure = RiskEngine.size(BTC, true, q, null, new BigDecimal("99.00"), BigDecimal.ONE, new BigDecimal("10000"),
            new BigDecimal("1"), DEFAULTS, new BigDecimal("1990")).orElseThrow();
        assertThat(exposure.volume()).isEqualTo("0.09");
        assertThat(exposure.limitedBy()).isEqualTo("EXPOSURE");
        RiskEngine.Size tiny = RiskEngine.size(BTC, true, q, null, new BigDecimal("70.10"), BigDecimal.ONE, new BigDecimal("10"),
            new BigDecimal("1"), DEFAULTS, BigDecimal.ZERO).orElseThrow();
        assertThat(tiny.volume()).isNull(); // 0.10 USD allowed, the minimum lot risks 0.30
        assertThat(RiskEngine.size(BTC, true, q, null, new BigDecimal("101.00"), BigDecimal.ONE, new BigDecimal("10000"),
            new BigDecimal("1"), DEFAULTS, BigDecimal.ZERO)).isEmpty(); // stop above a BUY entry
        assertThat(RiskEngine.size(BTC, false, q, null, new BigDecimal("130.00"), BigDecimal.ONE, new BigDecimal("10000"),
            new BigDecimal("1"), DEFAULTS, BigDecimal.ZERO).orElseThrow().entry()).isEqualTo("100.00"); // SELL enters at the bid
    }

    @Test
    void sizedVolumeIsAcceptedEvenWhenCentRoundingTouchesTheExposureCap() {
        // 1,984.985 open + 0.15 lots x 100.10 = 15.015 -> exactly the 2,000 cap, but evaluate() rounds 15.015 up to 15.02
        BigDecimal existing = new BigDecimal("1984.985");
        RiskEngine.Size s = RiskEngine.size(BTC, true, OK.quote(), null, new BigDecimal("99.00"), BigDecimal.ONE, new BigDecimal("10000"),
            new BigDecimal("1"), DEFAULTS, existing).orElseThrow();
        RiskEngine.Context c = with(OK, false, false, "ACTIVE", OK.quote(), 2.0, BigDecimal.ONE, 0, existing, BigDecimal.ZERO, false);
        assertThat(RiskEngine.evaluate(buy(s.volume(), "99.00", null), c).code()).isNull();
        assertThat(s.volume()).isEqualTo("0.14");
    }

    @Test
    void closedMarketIsRefusedBeforeAnyPriceCheck() {
        Instant sundayOpen = Instant.parse("2026-12-20T22:00:00Z");
        RiskEngine.Context closed = new RiskEngine.Context(false, false, "ACTIVE", OK.inst(), OK.quote(), OK.atrH1(),
            OK.quoteToUsd(), OK.equity(), OK.profile(), 0, BigDecimal.ZERO, BigDecimal.ZERO, false, NOW, new MarketHours.Closure(sundayOpen, "the weekend"));
        RiskEngine.Decision d = RiskEngine.evaluate(good, closed);
        assertThat(d.code()).isEqualTo("RISK_MARKET_CLOSED");
        assertThat(d.detail()).isEqualTo("The BTCUSD market is closed for the weekend. It reopens Sunday 22:00 UTC.");
        // halt and kill switch still win, so the user sees the reason they can act on first
        assertThat(RiskEngine.evaluate(good, new RiskEngine.Context(true, false, "ACTIVE", OK.inst(), OK.quote(), OK.atrH1(),
            OK.quoteToUsd(), OK.equity(), OK.profile(), 0, BigDecimal.ZERO, BigDecimal.ZERO, false, NOW, new MarketHours.Closure(sundayOpen, "the weekend"))).code())
            .isEqualTo("RISK_TRADING_HALTED");
    }

    @Test
    void validOrderPasses() {
        RiskEngine.Decision d = RiskEngine.evaluate(good, OK);
        assertThat(d.approved()).isTrue();
        // 1.10 from the stop plus 0.10 commission (0.1% of one BTC lot at 100.10)
        assertThat(d.snapshot()).containsEntry("entry", "100.10").containsEntry("riskUsd", "1.20").containsEntry("commissionUsd", "0.10");
    }

    @Test
    void pendingOrdersAreCheckedAtTheirOwnPriceAndMustWaitForIt() {
        // market: bid 100.00, ask 100.10
        RiskEngine.Intent buyLimit = new RiskEngine.Intent("LIMIT", "BUY", BigDecimal.ONE, new BigDecimal("94.00"), null, new BigDecimal("95.00"));
        RiskEngine.Decision d = RiskEngine.evaluate(buyLimit, OK);
        assertThat(d.approved()).isTrue();
        assertThat(d.snapshot()).containsEntry("entry", "95.00").containsEntry("riskUsd", "1.10"); // 1.00 + 0.095 commission
        assertThat(RiskEngine.evaluate(new RiskEngine.Intent("LIMIT", "BUY", BigDecimal.ONE, new BigDecimal("99.00"), null,
            new BigDecimal("100.10")), OK).detail()).isEqualTo("A buy limit must be below the current ask 100.10; use a market order to trade at that price now.");
        assertThat(RiskEngine.evaluate(new RiskEngine.Intent("STOP", "BUY", BigDecimal.ONE, new BigDecimal("99.00"), null,
            new BigDecimal("100.05")), OK).code()).isEqualTo("RISK_INVALID_PRICE");                      // a buy stop waits above the ask
        assertThat(RiskEngine.evaluate(new RiskEngine.Intent("STOP", "BUY", BigDecimal.ONE, new BigDecimal("106.00"), null,
            new BigDecimal("105.00")), OK).code()).isEqualTo("RISK_INVALID_STOP");                       // stop above a buy's entry
        assertThat(RiskEngine.evaluate(new RiskEngine.Intent("LIMIT", "SELL", BigDecimal.ONE, new BigDecimal("106.00"), null,
            new BigDecimal("99.90")), OK).detail()).isEqualTo("A sell limit must be above the current bid 100.00; use a market order to trade at that price now.");
        assertThat(RiskEngine.evaluate(new RiskEngine.Intent("STOP", "SELL", BigDecimal.ONE, new BigDecimal("101.00"), null,
            new BigDecimal("100.00")), OK).detail()).isEqualTo("A sell stop must be below the current bid 100.00.");
        assertThat(RiskEngine.evaluate(new RiskEngine.Intent("STOP", "SELL", BigDecimal.ONE, new BigDecimal("101.00"), null,
            new BigDecimal("99.00")), OK).approved()).isTrue();
    }

    @Test
    void commissionFollowsTheAssetClass() {
        Instrument eur = new Instrument("EURUSD", "FX", "Euro", new BigDecimal("0.0001"), 5, new BigDecimal("100000"),
            new BigDecimal("0.01"), new BigDecimal("0.01"), new BigDecimal("50"), "USD", "TWELVEDATA", "EUR/USD", true);
        Instrument nas = new Instrument("NAS100", "INDEX", "Nasdaq", BigDecimal.ONE, 1, BigDecimal.ONE,
            new BigDecimal("0.1"), new BigDecimal("0.1"), new BigDecimal("50"), "USD", "TWELVEDATA", "NDX", true);
        assertThat(RiskEngine.commissionUsd(eur, new BigDecimal("1.08"), new BigDecimal("0.10"), BigDecimal.ONE)).isEqualByComparingTo("0.70");
        assertThat(RiskEngine.commissionUsd(BTC, new BigDecimal("50000"), new BigDecimal("0.5"), BigDecimal.ONE)).isEqualByComparingTo("25.00");
        assertThat(RiskEngine.commissionUsd(nas, new BigDecimal("21000"), BigDecimal.ONE, BigDecimal.ONE)).isEqualByComparingTo("0");
    }

    @Test
    void eachCheckHasItsOwnCode() {
        Quote q = OK.quote();
        assertThat(code(good, c -> with(c, true, false, "ACTIVE", q, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, false))).isEqualTo("RISK_TRADING_HALTED");
        assertThat(code(good, c -> with(c, false, true, "ACTIVE", q, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, false))).isEqualTo("RISK_KILL_SWITCH");
        assertThat(code(good, c -> with(c, false, false, "FROZEN", q, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, false))).isEqualTo("RISK_ACCOUNT_INVALID");
        Quote old = new Quote("BTCUSD", q.bid(), q.ask(), NOW.minusSeconds(11), "BINANCE");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", old, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, false))).isEqualTo("RISK_STALE_PRICE");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", null, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, false))).isEqualTo("RISK_STALE_PRICE");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", q, 2.0, null, 0, BigDecimal.ZERO, BigDecimal.ZERO, false))).as("missing conversion").isEqualTo("RISK_STALE_PRICE");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", q, 2.0, BigDecimal.ONE, 5, BigDecimal.ZERO, BigDecimal.ZERO, false))).isEqualTo("RISK_MAX_POSITIONS");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", q, 2.0, BigDecimal.ONE, 0, new BigDecimal("1900"), BigDecimal.ZERO, false))).isEqualTo("RISK_MAX_EXPOSURE");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", q, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, new BigDecimal("-500"), false))).isEqualTo("RISK_DAILY_LOSS_LIMIT");
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", q, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, new BigDecimal("-499.99"), false))).isNull();
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", q, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, true))).isEqualTo("RISK_DUPLICATE_SUSPECTED");
    }

    @Test
    void stopTargetAndVolumeBoundaries() {
        assertThat(code(buy("1", "100.20", null), c -> c)).isEqualTo("RISK_INVALID_STOP"); // above entry
        assertThat(code(buy("1", "99.91", null), c -> c)).as("0.19 < 0.1 x ATR").isEqualTo("RISK_INVALID_STOP");
        assertThat(code(buy("1", "99.90", null), c -> c)).as("exactly 0.1 x ATR").isNull();
        assertThat(code(buy("1", "99.00", "100.00"), c -> c)).isEqualTo("RISK_INVALID_TARGET");
        Quote longScale = new Quote("BTCUSD", new BigDecimal("100.00000000"), new BigDecimal("100.10000000"), NOW, "BINANCE");
        RiskEngine.Context scaled = with(OK, false, false, "ACTIVE", longScale, 2.0, BigDecimal.ONE, 0, BigDecimal.ZERO, BigDecimal.ZERO, false);
        assertThat(RiskEngine.evaluate(buy("1", "100.20", null), scaled).detail()).as("entry shown at instrument precision")
            .isEqualTo("Stop loss must be on the losing side of the entry price 100.10.");
        assertThat(code(buy("0.009", "99.00", null), c -> c)).isEqualTo("RISK_VOLUME_LIMIT");
        assertThat(code(buy("0.015", "99.00", null), c -> c)).as("off lot step").isEqualTo("RISK_VOLUME_LIMIT");
        assertThat(code(buy("5.01", "99.00", null), c -> c)).as("above profile max lot").isEqualTo("RISK_VOLUME_LIMIT");
    }

    @Test
    void riskAndExposureLimitsAreExactAtTheBoundary() {
        // risk = (100.10 - SL) x vol + commission (0.1% of 5 x 100.10 = 0.50); 1% of 10,000 = 100 USD
        assertThat(code(buy("5", "80.20", null), c -> c)).as("risk 100.00 is allowed").isNotEqualTo("RISK_MAX_RISK_EXCEEDED");
        assertThat(code(buy("5", "80.19", null), c -> c)).isEqualTo("RISK_MAX_RISK_EXCEEDED");
        // notional 100.10 x 19.98 > 2000; with 1 lot existing 1899.90 + 100.10 = 2000.00 passes
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", c.quote(), 2.0, BigDecimal.ONE, 0, new BigDecimal("1899.90"), BigDecimal.ZERO, false))).isNull();
        assertThat(code(good, c -> with(c, false, false, "ACTIVE", c.quote(), 2.0, BigDecimal.ONE, 0, new BigDecimal("1899.91"), BigDecimal.ZERO, false))).isEqualTo("RISK_MAX_EXPOSURE");
    }
}
