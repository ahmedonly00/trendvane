package com.trendvane.marketdata;

import com.trendvane.instrument.InstrumentService;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import com.trendvane.shared.SessionRevocations;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Pushes quotes to the browser as server-sent events instead of the browser polling. Once a second each open stream
 * gets the quotes that changed since it last heard. A stream ends after five minutes (the client reconnects with a
 * current token) or at once when its session is signed out.
 */
@Component
@EnableScheduling
class QuoteStream {

    static final long MAX_AGE_MS = 5 * 60_000;
    static final int MAX_SYMBOLS = 10, MAX_PER_USER = 3, MAX_STREAMS = 1000;

    record Sub(UUID userId, String sessionId, List<String> symbols, SseEmitter emitter, Map<String, String> sent) {
        // identity, not value: `sent` changes while the sub is in a hash set, which would make remove() miss it
        @Override public boolean equals(Object o) { return this == o; }
        @Override public int hashCode() { return System.identityHashCode(this); }
    }

    private final Set<Sub> subs = ConcurrentHashMap.newKeySet();
    private final InstrumentService instruments;
    private final MarketDataController quotes;
    private final SessionRevocations revocations;

    QuoteStream(InstrumentService instruments, MarketDataController quotes, SessionRevocations revocations) {
        this.instruments = instruments;
        this.quotes = quotes;
        this.revocations = revocations;
    }

    SseEmitter open(UUID userId, UUID sessionId, String symbolsParam) {
        List<String> symbols = Arrays.stream(symbolsParam.split(",")).map(String::trim).filter(s -> !s.isEmpty())
            .map(s -> instruments.require(s).symbol()).distinct().toList();
        if (symbols.isEmpty() || symbols.size() > MAX_SYMBOLS) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "Give 1 to " + MAX_SYMBOLS + " symbols");
        }
        if (subs.size() >= MAX_STREAMS || subs.stream().filter(s -> s.userId().equals(userId)).count() >= MAX_PER_USER) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "TOO_MANY_STREAMS", "Too many open price streams");
        }
        SseEmitter emitter = new SseEmitter(MAX_AGE_MS);
        Sub sub = new Sub(userId, sessionId == null ? null : sessionId.toString(), symbols, emitter, new ConcurrentHashMap<>());
        emitter.onCompletion(() -> subs.remove(sub));
        emitter.onTimeout(() -> subs.remove(sub));
        emitter.onError(e -> subs.remove(sub));
        subs.add(sub);
        push(sub, new HashMap<>()); // first prices at once, not after a tick
        return emitter;
    }

    @Scheduled(fixedDelay = 1000)
    synchronized void tick() {
        if (subs.isEmpty()) return;
        Map<String, MarketDataController.QuoteDto> seen = new HashMap<>(); // one read per symbol per tick
        for (Sub sub : subs) {
            if (sub.sessionId() != null && revocations.isRevoked(sub.sessionId())) {
                subs.remove(sub);
                sub.emitter().complete();
                continue;
            }
            push(sub, seen);
        }
    }

    int open() {
        return subs.size();
    }

    private void push(Sub sub, Map<String, MarketDataController.QuoteDto> seen) {
        for (String symbol : sub.symbols()) {
            MarketDataController.QuoteDto q = seen.computeIfAbsent(symbol, quotes::quote);
            String key = q.bid() + "|" + q.ask() + "|" + q.dataStatus();
            if (key.equals(sub.sent().get(symbol))) continue;
            try {
                sub.emitter().send(SseEmitter.event().name("quote").data(q, MediaType.APPLICATION_JSON));
                sub.sent().put(symbol, key);
            } catch (Exception e) { // client went away
                subs.remove(sub);
                return;
            }
        }
    }

    @RestController
    static class Endpoint {

        private final QuoteStream stream;

        Endpoint(QuoteStream stream) {
            this.stream = stream;
        }

        @GetMapping(value = "/api/v1/stream/quotes", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
        SseEmitter quotes(@RequestParam String symbols, HttpServletResponse res) {
            res.setHeader("X-Accel-Buffering", "no"); // nginx must not buffer the event stream
            return stream.open(CurrentUser.id(), CurrentUser.sessionId(), symbols);
        }
    }
}
