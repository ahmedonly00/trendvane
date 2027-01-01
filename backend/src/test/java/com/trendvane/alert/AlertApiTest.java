package com.trendvane.alert;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import com.trendvane.marketdata.MarketDataService;
import com.trendvane.marketdata.Quote;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@IntegrationTest
class AlertApiTest {

    static final Instant WEDNESDAY = Instant.parse("2026-12-16T12:00:00Z");
    static final Instant SATURDAY = Instant.parse("2026-12-19T12:00:00Z");

    @Autowired MockMvc mvc;
    @Autowired AlertService alerts;
    @Autowired JdbcTemplate jdbc;
    @MockitoBean MarketDataService market;
    @MockitoBean Clock clock; // market hours only
    final Map<String, Quote> quotes = new ConcurrentHashMap<>();
    String auth;

    @BeforeEach
    void setUp() throws Exception {
        when(clock.instant()).thenReturn(WEDNESDAY);
        jdbc.update("UPDATE price_alerts SET status = 'CANCELLED' WHERE status = 'ACTIVE'"); // other tests' alerts stay out of evaluate()
        price("EURUSD", "1.07000");
        price("BTCUSD", "100.00");
        when(market.quote(anyString())).thenAnswer(inv -> Optional.ofNullable(quotes.get((String) inv.getArgument(0))));
        auth = TestAuth.newUserBearer(mvc);
    }

    void price(String symbol, String mid) {
        BigDecimal m = new BigDecimal(mid);
        quotes.put(symbol, new Quote(symbol, m, m, Instant.now(), "TEST"));
    }

    ResultActions create(String user, String symbol, String dir, String price, String note) throws Exception {
        String n = note == null ? "" : ",\"note\":\"" + note + "\"";
        return mvc.perform(post("/api/v1/alerts").header("Authorization", user).contentType(MediaType.APPLICATION_JSON)
            .content("{\"symbol\":\"%s\",\"direction\":\"%s\",\"price\":%s%s}".formatted(symbol, dir, price, n)));
    }

    String id(ResultActions r) throws Exception {
        return JsonPath.read(r.andReturn().getResponse().getContentAsString(), "$.id");
    }

    @Test
    void firesOnceWhenReachedAndNotifies() throws Exception {
        String up = id(create(auth, "eurusd", "above", "1.0750", "breakout").andExpect(status().isCreated())
            .andExpect(jsonPath("$.symbol").value("EURUSD")).andExpect(jsonPath("$.direction").value("ABOVE"))
            .andExpect(jsonPath("$.price").value("1.07500")).andExpect(jsonPath("$.status").value("ACTIVE")));
        String down = id(create(auth, "EURUSD", "BELOW", "1.0600", null).andExpect(status().isCreated()));

        assertThat(alerts.evaluate()).isZero();                  // 1.0700: neither level reached
        price("EURUSD", "1.07512");
        assertThat(alerts.evaluate()).isEqualTo(1);
        assertThat(alerts.evaluate()).isZero();                  // one-shot: never fires twice
        mvc.perform(get("/api/v1/alerts").param("status", "HISTORY").header("Authorization", auth))
            .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(up))
            .andExpect(jsonPath("$.items[0].status").value("TRIGGERED")).andExpect(jsonPath("$.items[0].triggeredPrice").value("1.07512"));
        mvc.perform(get("/api/v1/alerts").header("Authorization", auth))
            .andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(down));

        mvc.perform(get("/api/v1/notifications").header("Authorization", auth))
            .andExpect(jsonPath("$.unread").value(1)).andExpect(jsonPath("$.items[0].kind").value("PRICE_ALERT"))
            .andExpect(jsonPath("$.items[0].title").value("EURUSD rose to 1.07500"))
            .andExpect(jsonPath("$.items[0].body").value(org.hamcrest.Matchers.matchesPattern("Price 1\\.07512 at .+ UTC\\. Your note: breakout")))
            .andExpect(jsonPath("$.items[0].link").value("/markets/EURUSD"));

        price("EURUSD", "1.05990");
        assertThat(alerts.evaluate()).isEqualTo(1);
        String first = JsonPath.read(mvc.perform(get("/api/v1/notifications").header("Authorization", auth))
            .andExpect(jsonPath("$.unread").value(2)).andExpect(jsonPath("$.items[0].title").value("EURUSD fell to 1.06000"))
            .andReturn().getResponse().getContentAsString(), "$.items[0].id");
        mvc.perform(post("/api/v1/notifications/" + first + "/read").header("Authorization", auth)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/notifications").header("Authorization", auth)).andExpect(jsonPath("$.unread").value(1));
        mvc.perform(post("/api/v1/notifications/read-all").header("Authorization", auth)).andExpect(jsonPath("$.marked").value(1));
        mvc.perform(get("/api/v1/notifications").header("Authorization", auth))
            .andExpect(jsonPath("$.unread").value(0)).andExpect(jsonPath("$.items[1].readAt").exists());
    }

    @Test
    void closedMarketsAndStalePricesNeverFire() throws Exception {
        create(auth, "EURUSD", "ABOVE", "1.0750", null).andExpect(status().isCreated());
        create(auth, "BTCUSD", "ABOVE", "110", null).andExpect(status().isCreated());
        when(clock.instant()).thenReturn(SATURDAY);
        price("EURUSD", "1.0800");                               // the vendor's weekend quote
        price("BTCUSD", "111");
        assertThat(alerts.evaluate()).isEqualTo(1);              // crypto trades at weekends, forex does not
        when(clock.instant()).thenReturn(WEDNESDAY);
        quotes.put("EURUSD", new Quote("EURUSD", new BigDecimal("1.08"), new BigDecimal("1.08"), Instant.now().minusSeconds(600), "TEST"));
        assertThat(alerts.evaluate()).isZero();                  // a 10-minute-old price is not acted on
        price("EURUSD", "1.0800");
        assertThat(alerts.evaluate()).isEqualTo(1);
    }

    @Test
    void createIsCheckedAndAlreadyMetLevelsAreRefused() throws Exception {
        create(auth, "EURUSD", "ABOVE", "1.0650", null).andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.code").value("ALERT_ALREADY_MET"))
            .andExpect(jsonPath("$.message").value("EURUSD is already at or above 1.06500 (now 1.07000)."));
        create(auth, "EURUSD", "SIDEWAYS", "1.08", null).andExpect(status().isBadRequest());
        create(auth, "EURUSD", "ABOVE", "-1", null).andExpect(status().isBadRequest());
        create(auth, "EURUSD", "ABOVE", "1.08", "x".repeat(141)).andExpect(status().isBadRequest());
        create(auth, "NOPE", "ABOVE", "1.08", null).andExpect(status().isNotFound());
        quotes.remove("BTCUSD");                                 // no price: the level cannot be checked, the alert is kept
        create(auth, "BTCUSD", "BELOW", "90", null).andExpect(status().isCreated());
        for (int i = 0; i < AlertService.MAX_ACTIVE - 1; i++) create(auth, "EURUSD", "ABOVE", "2." + i, null).andExpect(status().isCreated());
        create(auth, "EURUSD", "ABOVE", "3", null).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("TOO_MANY_ALERTS"));
    }

    @Test
    void cancelAndPrivacy() throws Exception {
        String a = id(create(auth, "EURUSD", "ABOVE", "1.0750", null));
        String other = TestAuth.newUserBearer(mvc);
        mvc.perform(get("/api/v1/alerts").header("Authorization", other)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(post("/api/v1/alerts/" + a + "/cancel").header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(post("/api/v1/alerts/" + a + "/cancel").header("Authorization", auth)).andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(post("/api/v1/alerts/" + a + "/cancel").header("Authorization", auth)).andExpect(status().isConflict());
        price("EURUSD", "1.0800");
        assertThat(alerts.evaluate()).isZero();                  // cancelled alerts never fire

        String b = id(create(auth, "EURUSD", "ABOVE", "1.0900", null));
        price("EURUSD", "1.0950");
        alerts.evaluate();
        String n = JsonPath.read(mvc.perform(get("/api/v1/notifications").header("Authorization", auth))
            .andReturn().getResponse().getContentAsString(), "$.items[0].id");
        mvc.perform(get("/api/v1/notifications").header("Authorization", other)).andExpect(jsonPath("$.total").value(0));
        mvc.perform(post("/api/v1/notifications/" + n + "/read").header("Authorization", other)).andExpect(status().isNotFound());
        mvc.perform(get("/api/v1/notifications")).andExpect(status().isUnauthorized());
        assertThat(b).isNotBlank();
    }
}
