package com.trendvane.watchlist;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.trendvane.IntegrationTest;
import com.trendvane.TestAuth;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

@IntegrationTest
class WatchlistTest {

    @Autowired MockMvc mvc;

    @Test
    void addListRemoveIsPerUser() throws Exception {
        String alice = TestAuth.newUserBearer(mvc), bob = TestAuth.newUserBearer(mvc);
        mvc.perform(put("/api/v1/watchlist/eurusd").header("Authorization", alice)).andExpect(status().isNoContent());
        mvc.perform(put("/api/v1/watchlist/EURUSD").header("Authorization", alice)).andExpect(status().isNoContent()); // idempotent
        mvc.perform(put("/api/v1/watchlist/XAUUSD").header("Authorization", alice)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/watchlist").header("Authorization", alice))
            .andExpect(jsonPath("$.length()").value(2))
            .andExpect(jsonPath("$[0].symbol").value("EURUSD"))
            .andExpect(jsonPath("$[0].source").value("NONE")); // no provider in tests: no invented price
        mvc.perform(get("/api/v1/watchlist").header("Authorization", bob)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(delete("/api/v1/watchlist/EURUSD").header("Authorization", bob)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/watchlist").header("Authorization", alice)).andExpect(jsonPath("$.length()").value(2));
        mvc.perform(delete("/api/v1/watchlist/EURUSD").header("Authorization", alice)).andExpect(status().isNoContent());
        mvc.perform(get("/api/v1/watchlist").header("Authorization", alice)).andExpect(jsonPath("$.length()").value(1));
        mvc.perform(put("/api/v1/watchlist/NOPE").header("Authorization", alice)).andExpect(status().isNotFound());
    }
}
