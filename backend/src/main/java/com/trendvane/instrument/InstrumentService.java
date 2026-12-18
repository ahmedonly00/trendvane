package com.trendvane.instrument;

import com.trendvane.shared.ApiException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
public class InstrumentService {

    private final Map<String, Instrument> bySymbol;

    InstrumentService(JdbcTemplate jdbc) {
        // shortcut: catalogue is loaded once at startup; reload on change when admin editing exists (P2).
        this.bySymbol = jdbc.query("SELECT * FROM instruments ORDER BY asset_class, symbol", (rs, i) -> new Instrument(
                rs.getString("symbol"), rs.getString("asset_class"), rs.getString("display_name"),
                rs.getBigDecimal("pip_size").stripTrailingZeros(), rs.getInt("price_precision"),
                rs.getBigDecimal("contract_size").stripTrailingZeros(), rs.getBigDecimal("min_lot").stripTrailingZeros(),
                rs.getBigDecimal("lot_step").stripTrailingZeros(), rs.getBigDecimal("max_lot").stripTrailingZeros(),
                rs.getString("quote_currency"), rs.getString("provider"), rs.getString("provider_symbol"),
                rs.getBoolean("enabled")))
            .stream().collect(Collectors.toMap(Instrument::symbol, Function.identity(), (a, b) -> a,
                java.util.LinkedHashMap::new));
    }

    public List<Instrument> enabled() {
        return bySymbol.values().stream().filter(Instrument::enabled).toList();
    }

    public Optional<Instrument> find(String symbol) {
        return Optional.ofNullable(symbol == null ? null : bySymbol.get(symbol.toUpperCase())).filter(Instrument::enabled);
    }

    public Instrument require(String symbol) {
        return find(symbol).orElseThrow(() -> ApiException.notFound("Instrument " + symbol));
    }
}
