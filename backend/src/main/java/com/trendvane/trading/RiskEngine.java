package com.trendvane.trading;

import com.trendvane.instrument.Instrument;
import com.trendvane.marketdata.MarketHours;
import com.trendvane.marketdata.Quote;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Deterministic pre-trade checks, in order; the first failure wins. Nothing (including AI output) bypasses this.
 * See docs/architecture/trading-engine-design.md §4.
 */
final class RiskEngine {

    /** price: the limit or stop price of a pending order (the entry the checks use); null for a market order. */
    record Intent(String type, String side, BigDecimal volume, BigDecimal stopLoss, BigDecimal takeProfit, BigDecimal price) {
        boolean buy() {
            return side.equals("BUY");
        }
    }

    /**
     * Everything the checks need, loaded under the account lock. Nullable fields mean "could not be loaded", except
     * marketClosure, which is null while the instrument's market is open.
     */
    record Context(boolean halted, boolean killSwitch, String accountStatus, Instrument inst, Quote quote, Double atrH1,
                   BigDecimal quoteToUsd, BigDecimal equity, RiskProfile profile, int openPositions,
                   BigDecimal existingNotionalUsd, BigDecimal todayPnlUsd, boolean recentDuplicate, Instant now,
                   MarketHours.Closure marketClosure) {
    }

    record Decision(String code, String detail, Map<String, Object> snapshot) {
        boolean approved() {
            return code == null;
        }
    }

    static Duration maxQuoteAge(Instrument inst) {
        if (inst.assetClass().equals("CRYPTO")) return Duration.ofSeconds(10);
        // Twelve Data stamps prices to the minute and quotes are cached 20 s: a current price can carry an 80 s old time.
        return inst.provider().equals("TWELVEDATA") ? Duration.ofSeconds(90) : Duration.ofSeconds(30);
    }

    /**
     * Round-trip commission in USD, charged when an order fills. Same defaults as the backtester
     * (BacktestService.defaultCosts): 7 USD a lot for forex and gold, 0.1% of the value for crypto, none for indices.
     */
    static BigDecimal commissionUsd(Instrument inst, BigDecimal price, BigDecimal volume, BigDecimal quoteToUsd) {
        BigDecimal c = switch (inst.assetClass()) {
            case "FX", "METAL" -> new BigDecimal("7.00").multiply(volume);
            case "CRYPTO" -> price.multiply(inst.contractSize()).multiply(volume).multiply(quoteToUsd).multiply(new BigDecimal("0.001"));
            default -> BigDecimal.ZERO;
        };
        return c.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal leverageCap(Instrument inst) {
        return switch (inst.assetClass()) {
            case "FX" -> BigDecimal.valueOf(30);
            case "CRYPTO" -> BigDecimal.valueOf(2);
            default -> BigDecimal.valueOf(20);
        };
    }

    private RiskEngine() {
    }

    static Decision evaluate(Intent in, Context c) {
        Map<String, Object> snap = new LinkedHashMap<>();
        snap.put("equity", c.equity() == null ? null : c.equity().toPlainString());
        snap.put("openPositions", c.openPositions());
        if (c.halted()) return reject("RISK_TRADING_HALTED", "Trading is halted platform-wide.", snap);
        if (c.killSwitch()) return reject("RISK_KILL_SWITCH", "Your kill switch is on. Turn it off to trade.", snap);
        if (!"ACTIVE".equals(c.accountStatus())) return reject("RISK_ACCOUNT_INVALID", "Account is not active.", snap);
        // before the price checks: the vendor keeps quoting at weekends, so a fresh price does not mean a tradable market
        if (c.marketClosure() != null) {
            return reject("RISK_MARKET_CLOSED", c.marketClosure().message(c.inst().symbol()), snap);
        }
        Quote q = c.quote();
        if (q == null || !q.isFresh(maxQuoteAge(c.inst()), c.now()) || c.quoteToUsd() == null || c.equity() == null) {
            return reject("RISK_STALE_PRICE", "No fresh price (or currency conversion) available; order not filled.", snap);
        }
        BigDecimal market = in.buy() ? q.ask() : q.bid();
        BigDecimal entry = in.price() == null ? market : in.price();
        snap.put("bid", q.bid().toPlainString());
        snap.put("ask", q.ask().toPlainString());
        snap.put("quoteAsOf", q.asOf().toString());
        snap.put("spreadSimulated", q.spreadSimulated());
        if (in.price() != null) { // a pending order waits for the market to come to its price, so it must not be there already
            boolean below = in.buy() == in.type().equals("LIMIT"); // buy limit and sell stop wait below the market
            if (below ? in.price().compareTo(market) >= 0 : in.price().compareTo(market) <= 0) {
                String now = market.setScale(c.inst().pricePrecision(), RoundingMode.HALF_EVEN).toPlainString();
                return reject("RISK_INVALID_PRICE", "A %s %s must be %s the current %s %s%s.".formatted(in.side().toLowerCase(),
                    in.type().toLowerCase(), below ? "below" : "above", in.buy() ? "ask" : "bid", now,
                    in.type().equals("LIMIT") ? "; use a market order to trade at that price now" : ""), snap);
            }
        }
        if (c.atrH1() == null || c.atrH1().isNaN()) return reject("RISK_STALE_PRICE", "Volatility (ATR H1) unavailable.", snap);
        BigDecimal minStop = BigDecimal.valueOf(0.1 * c.atrH1());
        BigDecimal stopDist = in.buy() ? entry.subtract(in.stopLoss()) : in.stopLoss().subtract(entry);
        snap.put("atrH1", BigDecimal.valueOf(c.atrH1()).setScale(c.inst().pricePrecision(), RoundingMode.HALF_EVEN).toPlainString());
        String shownEntry = entry.setScale(c.inst().pricePrecision(), RoundingMode.HALF_EVEN).toPlainString(); // providers send up to 8 dp
        if (stopDist.signum() <= 0) return reject("RISK_INVALID_STOP", "Stop loss must be on the losing side of the entry price " + shownEntry + ".", snap);
        if (stopDist.compareTo(minStop) < 0) return reject("RISK_INVALID_STOP", "Stop loss is closer than 0.1 x ATR(14, H1) to entry.", snap);
        if (in.takeProfit() != null) {
            BigDecimal tpDist = in.buy() ? in.takeProfit().subtract(entry) : entry.subtract(in.takeProfit());
            if (tpDist.signum() <= 0) return reject("RISK_INVALID_TARGET", "Take profit must be on the winning side of the entry price " + shownEntry + ".", snap);
        }
        Instrument inst = c.inst();
        BigDecimal maxLot = inst.maxLot().min(c.profile().maxLot());
        if (in.volume().compareTo(inst.minLot()) < 0 || in.volume().compareTo(maxLot) > 0
            || in.volume().remainder(inst.lotStep()).signum() != 0) {
            return reject("RISK_VOLUME_LIMIT", "Volume must be between %s and %s in steps of %s."
                .formatted(inst.minLot().stripTrailingZeros().toPlainString(), maxLot.stripTrailingZeros().toPlainString(),
                    inst.lotStep().stripTrailingZeros().toPlainString()), snap);
        }
        BigDecimal units = in.volume().multiply(inst.contractSize());
        BigDecimal commission = commissionUsd(inst, entry, in.volume(), c.quoteToUsd());
        BigDecimal riskUsd = stopDist.multiply(units).multiply(c.quoteToUsd()).add(commission).setScale(2, RoundingMode.HALF_EVEN);
        snap.put("commissionUsd", commission.toPlainString());
        BigDecimal maxRiskUsd = c.equity().multiply(c.profile().maxRiskPctPerTrade()).movePointLeft(2).setScale(2, RoundingMode.HALF_EVEN);
        snap.put("riskUsd", riskUsd.toPlainString());
        snap.put("maxRiskUsd", maxRiskUsd.toPlainString());
        if (riskUsd.compareTo(maxRiskUsd) > 0) {
            return reject("RISK_MAX_RISK_EXCEEDED", "Risk %s USD exceeds the per-trade limit of %s USD.".formatted(riskUsd, maxRiskUsd), snap);
        }
        if (c.openPositions() >= c.profile().maxOpenPositions()) {
            return reject("RISK_MAX_POSITIONS", "Already at the maximum of " + c.profile().maxOpenPositions() + " open positions.", snap);
        }
        BigDecimal notional = entry.multiply(units).multiply(c.quoteToUsd()).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal maxNotional = c.equity().multiply(c.profile().maxExposurePctPerInstrument()).movePointLeft(2)
            .multiply(leverageCap(inst)).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal totalNotional = notional.add(c.existingNotionalUsd());
        snap.put("notionalUsd", notional.toPlainString());
        snap.put("maxNotionalUsd", maxNotional.toPlainString());
        if (totalNotional.compareTo(maxNotional) > 0) {
            return reject("RISK_MAX_EXPOSURE", "Exposure to %s would be %s USD, above the limit of %s USD."
                .formatted(inst.symbol(), totalNotional, maxNotional), snap);
        }
        BigDecimal maxDailyLoss = c.equity().multiply(c.profile().maxDailyLossPct()).movePointLeft(2);
        snap.put("todayPnlUsd", c.todayPnlUsd().toPlainString());
        if (c.todayPnlUsd().negate().compareTo(maxDailyLoss) >= 0) {
            return reject("RISK_DAILY_LOSS_LIMIT", "Today's loss has reached the daily limit.", snap);
        }
        if (c.recentDuplicate()) {
            return reject("RISK_DUPLICATE_SUSPECTED", "An identical order was placed seconds ago. Use the same Idempotency-Key to retry.", snap);
        }
        snap.put("entry", entry.toPlainString());
        return new Decision(null, null, snap);
    }

    /** limitedBy: RISK, MAX_LOT or EXPOSURE, whichever gave the smallest volume. */
    record Size(String entry, String stopDistance, String riskPerLotUsd, String maxRiskUsd, String volume, String riskUsd,
                String limitedBy) {
    }

    /**
     * Largest volume that passes the risk, lot and exposure checks of evaluate() (same formulas), rounded down to the lot step.
     * volume is null when even the minimum lot fails. Empty if the stop is on the wrong side.
     */
    static Optional<Size> size(Instrument inst, boolean buy, Quote q, BigDecimal price, BigDecimal stopLoss, BigDecimal quoteToUsd,
                               BigDecimal equity, BigDecimal riskPct, RiskProfile profile, BigDecimal existingNotionalUsd) {
        BigDecimal entry = price != null ? price : buy ? q.ask() : q.bid();
        BigDecimal stopDist = buy ? entry.subtract(stopLoss) : stopLoss.subtract(entry);
        if (stopDist.signum() <= 0) return Optional.empty();
        // commission is part of the risk, as in evaluate(); per lot it is linear in volume, so one lot's worth is exact
        BigDecimal riskPerLot = stopDist.multiply(inst.contractSize()).multiply(quoteToUsd)
            .add(commissionUsd(inst, entry, BigDecimal.ONE, quoteToUsd));
        BigDecimal maxRisk = equity.multiply(riskPct).movePointLeft(2).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal byRisk = steps(maxRisk, riskPerLot, inst);
        // evaluate() rounds the commission for the whole volume once, which can differ from one lot's rounded amount by a cent
        while (byRisk.signum() > 0 && stopDist.multiply(byRisk).multiply(inst.contractSize()).multiply(quoteToUsd)
                .add(commissionUsd(inst, entry, byRisk, quoteToUsd)).setScale(2, RoundingMode.HALF_EVEN).compareTo(maxRisk) > 0) {
            byRisk = byRisk.subtract(inst.lotStep());
        }
        BigDecimal maxNotional = equity.multiply(profile.maxExposurePctPerInstrument()).movePointLeft(2)
            .multiply(leverageCap(inst)).setScale(2, RoundingMode.HALF_EVEN);
        BigDecimal perLotNotional = entry.multiply(inst.contractSize()).multiply(quoteToUsd);
        BigDecimal byExposure = steps(maxNotional.subtract(existingNotionalUsd).max(BigDecimal.ZERO), perLotNotional, inst);
        // evaluate() rounds the new notional to cents before comparing, which can tip an exact fit over the cap
        while (byExposure.signum() > 0 && byExposure.multiply(perLotNotional).setScale(2, RoundingMode.HALF_EVEN)
                .add(existingNotionalUsd).compareTo(maxNotional) > 0) {
            byExposure = byExposure.subtract(inst.lotStep());
        }
        BigDecimal byLot = inst.maxLot().min(profile.maxLot());
        BigDecimal vol = byRisk.min(byExposure).min(byLot);
        String limitedBy = vol.compareTo(byRisk) == 0 ? "RISK" : vol.compareTo(byExposure) == 0 ? "EXPOSURE" : "MAX_LOT";
        boolean tooSmall = vol.compareTo(inst.minLot()) < 0;
        return Optional.of(new Size(entry.toPlainString(), stopDist.toPlainString(),
            riskPerLot.setScale(2, RoundingMode.HALF_EVEN).toPlainString(), maxRisk.toPlainString(),
            tooSmall ? null : vol.stripTrailingZeros().toPlainString(),
            tooSmall ? null : riskPerLot.multiply(vol).setScale(2, RoundingMode.HALF_EVEN).toPlainString(), limitedBy));
    }

    /** How many whole lot steps fit in budget at perLot each, as a volume. */
    private static BigDecimal steps(BigDecimal budget, BigDecimal perLot, Instrument inst) {
        return budget.divide(perLot.multiply(inst.lotStep()), 0, RoundingMode.FLOOR).multiply(inst.lotStep());
    }

    private static Decision reject(String code, String detail, Map<String, Object> snap) {
        return new Decision(code, detail, snap);
    }
}
