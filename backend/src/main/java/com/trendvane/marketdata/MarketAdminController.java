package com.trendvane.marketdata;

import java.util.List;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Data provider health for operators (admin only, see SecurityConfig). */
@RestController
class MarketAdminController {

    record ProvidersDto(List<MarketDataService.ProviderHealth> providers, String binanceStream) {
    }

    private final MarketDataService market;
    private final ObjectProvider<BinanceStream> stream;

    MarketAdminController(MarketDataService market, ObjectProvider<BinanceStream> stream) {
        this.market = market;
        this.stream = stream;
    }

    @GetMapping("/api/v1/admin/providers")
    ProvidersDto providers() {
        BinanceStream s = stream.getIfAvailable();
        return new ProvidersDto(market.health(), s == null ? "OFF" : s.connected ? "CONNECTED" : "RECONNECTING");
    }
}
