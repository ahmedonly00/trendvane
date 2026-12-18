package com.trendvane.watchlist;

import com.trendvane.instrument.Instrument;
import com.trendvane.instrument.InstrumentService;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Quote;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/watchlist")
class WatchlistController {

    static final int MAX_ITEMS = 30;

    private final JdbcTemplate jdbc;
    private final InstrumentService instruments;
    private final MarketDataService market;

    WatchlistController(JdbcTemplate jdbc, InstrumentService instruments, MarketDataService market) {
        this.jdbc = jdbc;
        this.instruments = instruments;
        this.market = market;
    }

    record Item(String symbol, String displayName, String assetClass, int pricePrecision, String bid, String ask,
                Instant asOf, String source) {
    }

    @GetMapping
    List<Item> list() {
        List<String> symbols = jdbc.queryForList(
            "SELECT symbol FROM watchlist_items WHERE user_id = ? ORDER BY position, created_at", String.class, CurrentUser.id());
        return symbols.stream().map(instruments::find).flatMap(java.util.Optional::stream).map(this::item).toList();
    }

    @PutMapping("/{symbol}")
    ResponseEntity<Void> add(@PathVariable String symbol) {
        Instrument inst = instruments.require(symbol);
        UUID user = CurrentUser.id();
        Integer count = jdbc.queryForObject("SELECT count(*) FROM watchlist_items WHERE user_id = ?", Integer.class, user);
        if (count != null && count >= MAX_ITEMS) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_CONTENT, "WATCHLIST_FULL", "Watchlist is limited to " + MAX_ITEMS + " instruments");
        }
        jdbc.update("""
            INSERT INTO watchlist_items (user_id, symbol, position)
            VALUES (?, ?, (SELECT coalesce(max(position), 0) + 1 FROM watchlist_items WHERE user_id = ?))
            ON CONFLICT DO NOTHING""", user, inst.symbol(), user);
        return ResponseEntity.noContent().build();
    }

    @DeleteMapping("/{symbol}")
    ResponseEntity<Void> remove(@PathVariable String symbol) {
        jdbc.update("DELETE FROM watchlist_items WHERE user_id = ? AND symbol = ?", CurrentUser.id(), symbol.toUpperCase());
        return ResponseEntity.noContent().build();
    }

    private Item item(Instrument i) {
        Quote q = market.quote(i.symbol()).orElse(null);
        return new Item(i.symbol(), i.displayName(), i.assetClass(), i.pricePrecision(),
            q == null ? null : q.bid().toPlainString(), q == null ? null : q.ask().toPlainString(),
            q == null ? null : q.asOf(), q == null ? "NONE" : q.source());
    }
}
