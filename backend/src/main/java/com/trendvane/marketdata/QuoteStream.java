package com.trendvane.marketdata;

import com.trendvane.instrument.InstrumentService;
import com.trendvane.shared.ApiException;
import com.trendvane.shared.CurrentUser;
import com.trendvane.shared.SessionRevocations;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.annotation.PreDestroy;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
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
    static final long TICK_WAIT_MS = 500, STALL_MS = 30_000, HEARTBEAT_MS = 15_000;

    record Sub(UUID userId, String sessionId, List<String> symbols, SseEmitter emitter, Map<String, String> sent,
               AtomicLong busySince, AtomicLong lastSent) {
        // identity, not value: `sent` changes while the sub is in a hash set, which would make remove() miss it
        @Override public boolean equals(Object o) { return this == o; }
        @Override public int hashCode() { return System.identityHashCode(this); }
    }

    private final Set<Sub> subs = ConcurrentHashMap.newKeySet();
    // one virtual thread per send: a client that stops reading blocks only its own send, never the others
    private final ExecutorService sends = Executors.newVirtualThreadPerTaskExecutor();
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
        Sub sub = subscribe(userId, sessionId == null ? null : sessionId.toString(), symbols, emitter);
        Map<String, MarketDataController.QuoteDto> now = new HashMap<>();
        symbols.forEach(s -> now.put(s, quotes.quote(s)));
        push(sub, now); // first prices at once, not after a tick
        return emitter;
    }

    Sub subscribe(UUID userId, String sessionId, List<String> symbols, SseEmitter emitter) {
        Sub sub = new Sub(userId, sessionId, symbols, emitter, new ConcurrentHashMap<>(), new AtomicLong(), new AtomicLong(System.currentTimeMillis()));
        emitter.onCompletion(() -> subs.remove(sub));
        emitter.onTimeout(() -> subs.remove(sub));
        emitter.onError(e -> subs.remove(sub));
        subs.add(sub);
        return sub;
    }

    @Scheduled(fixedDelay = 1000)
    synchronized void tick() {
        if (subs.isEmpty()) return;
        List<Sub> live = new ArrayList<>(subs);
        Set<String> revoked = revocations.revokedAmong(live.stream().map(Sub::sessionId).filter(Objects::nonNull).distinct().toList());
        Map<String, MarketDataController.QuoteDto> seen = new HashMap<>(); // one read per symbol per tick, before any send
        for (Sub sub : live) for (String s : sub.symbols()) seen.computeIfAbsent(s, quotes::quote);
        long now = System.currentTimeMillis();
        List<CompletableFuture<Void>> running = new ArrayList<>();
        for (Sub sub : live) {
            if (sub.sessionId() != null && revoked.contains(sub.sessionId())) {
                subs.remove(sub);
                sub.emitter().complete();
                continue;
            }
            long busy = sub.busySince().get();
            if (busy != 0) { // its last send has not finished: skip it, and drop it once it is clearly stuck
                if (now - busy > STALL_MS) {
                    subs.remove(sub);
                    sub.emitter().complete();
                }
                continue;
            }
            sub.busySince().set(now);
            running.add(CompletableFuture.runAsync(() -> {
                try {
                    push(sub, seen);
                } finally {
                    sub.busySince().set(0);
                }
            }, sends));
        }
        try { // bounded: a slow client delays no tick by more than this
            CompletableFuture.allOf(running.toArray(CompletableFuture[]::new)).get(TICK_WAIT_MS, TimeUnit.MILLISECONDS);
        } catch (TimeoutException | ExecutionException e) {
            // the slow sends carry on in the background and are skipped until they finish
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @PreDestroy
    void stop() {
        sends.shutdownNow();
    }

    int open() {
        return subs.size();
    }

    private void push(Sub sub, Map<String, MarketDataController.QuoteDto> seen) {
        try {
            for (String symbol : sub.symbols()) {
                MarketDataController.QuoteDto q = seen.get(symbol);
                String key = q.bid() + "|" + q.ask() + "|" + q.dataStatus();
                if (key.equals(sub.sent().get(symbol))) continue;
                sub.emitter().send(SseEmitter.event().name("quote").data(q, MediaType.APPLICATION_JSON));
                sub.sent().put(symbol, key);
                sub.lastSent().set(System.currentTimeMillis());
            }
            // nothing changed for a while: a comment line keeps proxies open and finds clients that have gone
            if (System.currentTimeMillis() - sub.lastSent().get() >= HEARTBEAT_MS) {
                sub.emitter().send(SseEmitter.event().comment("keep-alive"));
                sub.lastSent().set(System.currentTimeMillis());
            }
        } catch (Exception e) { // client went away
            subs.remove(sub);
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
