package com.trendvane.backtest;

import com.trendvane.instrument.Instrument;
import com.trendvane.marketdata.Candle;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Bar-loop backtest (trading-engine-design.md §9). Deterministic and free of I/O.
 * <ul>
 *   <li>A signal is read on the close of bar i and fills at the open of bar i+1 plus half the spread plus slippage,
 *       so no decision uses data from a bar that has not closed yet.</li>
 *   <li>Stop and target are checked within each bar, the entry bar included. If both are touched, the stop counts
 *       first; a bar that opens beyond the stop fills at its open (worse than the stop).</li>
 *   <li>One position at a time, sized to risk riskPct of the current balance; commission per lot, round trip.</li>
 * </ul>
 * shortcut: drawdown is measured on closed trades, not bar by bar; upgrade when intrabar equity is shown.
 */
final class BacktestEngine {

    static final BigDecimal STARTING_BALANCE = new BigDecimal("10000.00");
    static final int MIN_TRADES_FOR_STATS = 30;

    /** All in price units except commission (USD per lot, charged once per round trip). */
    record Costs(BigDecimal spread, BigDecimal slippage, BigDecimal commissionPerLot) {
    }

    record Trade(String side, Instant entryTime, String entryPrice, Instant exitTime, String exitPrice, String exitReason,
                 String volume, String stopLoss, String takeProfit, String pnl, String rMultiple) {
    }

    record EquityPoint(Instant time, String balance) {
    }

    record Metrics(int trades, int wins, int losses, String winRatePct, String netPnl, String returnPct, String grossProfit,
                   String grossLoss, String profitFactor, String maxDrawdownPct, String expectancyR, String commission,
                   int skippedSignals, String startingBalance, String endingBalance, int bars, Instant from, Instant to,
                   List<String> warnings) {
    }

    record Result(Metrics metrics, List<Trade> trades, List<EquityPoint> equity) {
    }

    private record Open(boolean buy, Instant entryTime, double entry, double stop, double target, double volume, double riskUsd) {
    }

    private BacktestEngine() {
    }

    static Result run(Instrument inst, StrategyDefinition def, List<Candle> bars, Costs costs) {
        Operands ops = new Operands(bars);
        int prec = inst.pricePrecision();
        double contract = inst.contractSize().doubleValue(), lotStep = inst.lotStep().doubleValue();
        double minLot = inst.minLot().doubleValue(), maxLot = inst.maxLot().doubleValue();
        double halfSpread = costs.spread().doubleValue() / 2, slip = costs.slippage().doubleValue();
        double commissionPerLot = costs.commissionPerLot().doubleValue();
        double atrMult = def.stopLoss().atrMultiple().doubleValue();
        double rMult = def.takeProfit() == null ? Double.NaN : def.takeProfit().rMultiple().doubleValue();
        double riskPct = def.riskPct().doubleValue();

        double balance = STARTING_BALANCE.doubleValue(), peak = balance, maxDd = 0, commissionPaid = 0;
        List<Trade> trades = new ArrayList<>();
        List<EquityPoint> equity = new ArrayList<>();
        List<Double> rs = new ArrayList<>();
        if (!bars.isEmpty()) equity.add(new EquityPoint(bars.getFirst().openTime(), money(balance)));
        int skipped = 0;
        Boolean pending = null;      // side signalled on the previous bar's close
        double pendingDist = 0;      // its stop distance, fixed on the signal bar
        Open pos = null;

        for (int i = 0; i < bars.size(); i++) {
            Candle b = bars.get(i);
            double open = b.open().doubleValue(), high = b.high().doubleValue(), low = b.low().doubleValue();

            if (pending != null && pos == null && balance > 0) {
                boolean buy = pending;
                double entry = buy ? open + halfSpread + slip : open - halfSpread - slip;
                double perLotRisk = pendingDist * contract * toUsd(inst, entry);
                double volume = Math.min(Math.floor(balance * riskPct / 100 / perLotRisk / lotStep + 1e-9) * lotStep, maxLot);
                if (volume + 1e-9 < minLot) {
                    skipped++; // even the minimum lot risks more than allowed
                } else {
                    double stop = buy ? entry - pendingDist : entry + pendingDist;
                    double target = Double.isNaN(rMult) ? Double.NaN : buy ? entry + rMult * pendingDist : entry - rMult * pendingDist;
                    pos = new Open(buy, b.openTime(), entry, stop, target, volume, perLotRisk * volume);
                }
                pending = null;
            }

            if (pos != null) {
                Double exit = null;
                String reason = null;
                boolean stopHit = pos.buy() ? low <= pos.stop() : high >= pos.stop();
                boolean targetHit = !Double.isNaN(pos.target()) && (pos.buy() ? high >= pos.target() : low <= pos.target());
                if (stopHit) { // checked first: if both are touched in one bar, assume the stop
                    boolean gapped = pos.buy() ? open <= pos.stop() : open >= pos.stop();
                    exit = gapped ? open : pos.stop();
                    reason = "STOP_LOSS";
                } else if (targetHit) {
                    exit = pos.target();
                    reason = "TAKE_PROFIT";
                } else if (i == bars.size() - 1) {
                    exit = b.close().doubleValue();
                    reason = "END_OF_DATA";
                }
                if (exit != null) {
                    double fill = pos.buy() ? exit - halfSpread - slip : exit + halfSpread + slip;
                    double commission = commissionPerLot * pos.volume();
                    double pnl = (pos.buy() ? fill - pos.entry() : pos.entry() - fill) * pos.volume() * contract * toUsd(inst, fill) - commission;
                    balance += pnl;
                    commissionPaid += commission;
                    double r = pnl / pos.riskUsd();
                    rs.add(r);
                    trades.add(new Trade(pos.buy() ? "BUY" : "SELL", pos.entryTime(), price(pos.entry(), prec), b.openTime(),
                        price(fill, prec), reason, lots(pos.volume(), inst), price(pos.stop(), prec),
                        Double.isNaN(pos.target()) ? null : price(pos.target(), prec), money(pnl), scale(r, 2)));
                    equity.add(new EquityPoint(b.openTime(), money(balance)));
                    peak = Math.max(peak, balance);
                    maxDd = Math.max(maxDd, (peak - balance) / peak * 100);
                    pos = null;
                }
            }

            // Signal on this bar's close; needs a next bar to fill on.
            if (pos == null && i < bars.size() - 1) {
                boolean l = ops.allHold(def.longs(), i), s = ops.allHold(def.shorts(), i);
                double dist = atrMult * ops.atr(i);
                if (l != s && dist > 0) { // both sides at once: no trade
                    pending = l;
                    pendingDist = dist;
                }
            }
        }

        return new Result(metrics(trades, rs, balance, maxDd, commissionPaid, skipped, bars), trades, equity);
    }

    private static Metrics metrics(List<Trade> trades, List<Double> rs, double balance, double maxDd, double commission,
                                   int skipped, List<Candle> bars) {
        double grossProfit = 0, grossLoss = 0;
        int wins = 0;
        for (Trade t : trades) {
            double p = Double.parseDouble(t.pnl());
            if (p > 0) {
                wins++;
                grossProfit += p;
            } else {
                grossLoss += p;
            }
        }
        double start = STARTING_BALANCE.doubleValue(), net = balance - start;
        List<String> warnings = new ArrayList<>();
        if (trades.size() < MIN_TRADES_FOR_STATS) {
            warnings.add("Only " + trades.size() + " trades: fewer than " + MIN_TRADES_FOR_STATS + " is too few to judge a strategy.");
        }
        if (skipped > 0) warnings.add(skipped + " signals were skipped: even the minimum lot risked more than allowed.");
        return new Metrics(trades.size(), wins, trades.size() - wins,
            trades.isEmpty() ? null : scale(100.0 * wins / trades.size(), 1), money(net), scale(net / start * 100, 2),
            money(grossProfit), money(grossLoss), grossLoss == 0 ? null : scale(grossProfit / -grossLoss, 2), scale(maxDd, 2),
            rs.isEmpty() ? null : scale(rs.stream().mapToDouble(Double::doubleValue).average().orElse(0), 2), money(commission),
            skipped, money(start), money(balance), bars.size(), bars.isEmpty() ? null : bars.getFirst().openTime(),
            bars.isEmpty() ? null : bars.getLast().openTime(), warnings);
    }

    /** USD value of one unit of quote currency: 1 for xxxUSD, 1/price for USDxxx (the catalogue has no crosses). */
    static double toUsd(Instrument inst, double price) {
        if ("USD".equals(inst.quoteCurrency())) return 1;
        if (inst.symbol().startsWith("USD")) return 1 / price;
        throw new IllegalArgumentException(inst.symbol() + ": no USD conversion for a cross pair");
    }

    static boolean supported(Instrument inst) {
        return "USD".equals(inst.quoteCurrency()) || inst.symbol().startsWith("USD");
    }

    private static String money(double v) {
        return scale(v, 2);
    }

    private static String price(double v, int prec) {
        return scale(v, prec);
    }

    private static String lots(double v, Instrument inst) {
        return BigDecimal.valueOf(v).setScale(inst.lotStep().scale(), RoundingMode.HALF_EVEN).stripTrailingZeros().toPlainString();
    }

    private static String scale(double v, int s) {
        return BigDecimal.valueOf(v).setScale(s, RoundingMode.HALF_EVEN).toPlainString();
    }
}
