package com.trendvane;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.JsonPath;
import java.util.Random;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;

/** Registers a fresh user and returns an "Authorization" header value. */
public final class TestAuth {

    private static final Random RND = new Random();

    private TestAuth() {
    }

    public static String newUserBearer(MockMvc mvc) throws Exception {
        String email = "u-" + UUID.randomUUID() + "@example.com";
        // Own client address per user, so the per-IP register/login rate limits don't leak between test classes.
        RequestPostProcessor ip = r -> { r.setRemoteAddr("10.%d.%d.%d".formatted(RND.nextInt(256), RND.nextInt(256), RND.nextInt(1, 255))); return r; };
        mvc.perform(post("/api/v1/auth/register").with(ip).contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\"%s\",\"password\":\"test-password-123\",\"displayName\":\"T\"}".formatted(email)));
        String body = mvc.perform(post("/api/v1/auth/login").with(ip).contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"%s\",\"password\":\"test-password-123\"}".formatted(email)))
            .andReturn().getResponse().getContentAsString();
        return "Bearer " + JsonPath.read(body, "$.accessToken");
    }
}
