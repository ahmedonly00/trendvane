package com.trendvane.marketdata;

import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class MarketDataController {

    private final MarketDataService market;
    private final InstrumentService instruments;
    private final MarketHours hours;

    MarketDataController(MarketDataService market, InstrumentService instruments, MarketHours hours) {
        this.market = market;
        this.instruments = instruments;
        this.hours = hours;
    }

    /** Closed overrides LIVE/STALE; UNAVAILABLE (nothing to show) stays as it is. */
    private DataStatus status(Instrument inst, DataStatus fromData) {
        return fromData != DataStatus.UNAVAILABLE && !hours.isOpen(inst) ? DataStatus.CLOSED : fromData;
    }

    record CandleDto(long t, String o, String h, String l, String c, String v, boolean complete) {
        static CandleDto of(Candle c) {
            return new CandleDto(c.openTime().getEpochSecond(), c.open().toPlainString(), c.high().toPlainString(),
                c.low().toPlainString(), c.close().toPlainString(), c.volume().toPlainString(), c.complete());
        }
    }

    record SeriesDto(String symbol, String timeframe, String source, Instant asOf, DataStatus dataStatus, String message,
                     List<CandleDto> candles) {
    }

    /** marketReopensAt and marketClosedFor ("the weekend", "New Year's Day") are set only while dataStatus is CLOSED. */
    record QuoteDto(String symbol, String bid, String ask, String mid, String spread, Instant asOf, String source,
                    DataStatus dataStatus, String dayChangePct, boolean spreadSimulated, Instant marketReopensAt,
                    String marketClosedFor) {
    }

    @GetMapping("/instruments/{symbol}/candles")
    SeriesDto candles(@PathVariable String symbol, @RequestParam(defaultValue = "H1") String tf,
                      @RequestParam(defaultValue = "300") int limit) {
        CandleSeries s = market.series(symbol, Timeframe.parse(tf), limit);
        return new SeriesDto(s.symbol(), s.timeframe().name(), s.source(), s.asOf(),
            status(instruments.require(s.symbol()), s.dataStatus()), s.message(),
            s.candles().stream().map(CandleDto::of).toList());
    }

    @GetMapping("/instruments/{symbol}/quote")
    QuoteDto quote(@PathVariable String symbol) {
        Instrument inst = instruments.require(symbol);
        MarketHours.Closure closed = hours.closure(inst).orElse(null);
        return market.quote(symbol).map(q -> {
            boolean fresh = q.isFresh(Duration.ofMinutes(2), Instant.now());
            return new QuoteDto(q.symbol(), q.bid().toPlainString(), q.ask().toPlainString(), q.mid().toPlainString(),
                q.spread().toPlainString(), q.asOf(), q.source(), status(inst, fresh ? DataStatus.LIVE : DataStatus.STALE),
                dayChange(symbol, q.mid()), q.spreadSimulated(),
                closed == null ? null : closed.reopensAt(), closed == null ? null : closed.reason());
        }).orElseGet(() -> new QuoteDto(inst.symbol(), null, null, null, null, null, "NONE", DataStatus.UNAVAILABLE, null, false, null, null));
    }

    @GetMapping("/market/status")
    Map<String, Object> status() {
        return Map.of("providers", market.providerStatus());
    }

    private String dayChange(String symbol, BigDecimal mid) {
        List<Candle> d = market.series(symbol, Timeframe.D1, 2).completeCandles();
        if (d.isEmpty()) return null;
        BigDecimal prevClose = d.getLast().close();
        return mid.subtract(prevClose).multiply(BigDecimal.valueOf(100)).divide(prevClose, 2, RoundingMode.HALF_EVEN).toPlainString();
    }
}
