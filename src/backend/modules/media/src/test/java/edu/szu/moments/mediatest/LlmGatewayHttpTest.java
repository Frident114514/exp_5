package edu.szu.moments.mediatest;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.szu.moments.media.search.LlmGatewayClient;
import edu.szu.moments.media.search.SearchProperties;
import edu.szu.moments.media.search.SearchModels.PostWritingStyle;
import org.junit.jupiter.api.Test;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.*;

class LlmGatewayHttpTest {
    private static LlmGatewayClient client(HttpServer server, int max) {
        SearchProperties p = new SearchProperties();
        p.setLlmBaseUrl("http://127.0.0.1:" + server.getAddress().getPort() + "/v1");
        p.setLlmApiKey("test-only");
        p.setLlmMaxConcurrent(max);
        return new LlmGatewayClient(p, new ObjectMapper(), Clock.systemUTC());
    }
    private static void respond(com.sun.net.httpserver.HttpExchange exchange, int status, String body)
            throws java.io.IOException {
        exchange.getRequestBody().readAllBytes();
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var out = exchange.getResponseBody()) { out.write(bytes); }
    }
    private static final String OK = "{\"choices\":[{\"message\":{\"content\":\"{\\\"suggestedText\\\":\\\"校园晚霞\\\",\\\"suggestedTags\\\":[\\\"校园\\\"]}\"}}]}";

    @Test
    void onlyExplicitImageCapabilityErrorsPermitTextFallback() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger code = new AtomicInteger(500);
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/v1/chat/completions", e -> {
            requests.incrementAndGet();
            respond(e, code.get(), "{\"error\":{\"message\":\"image_url is not supported\"}}");
        });
        server.start();
        try {
            var client = client(server, 1);
            for (int status : new int[]{401, 403, 404, 429, 500, 502, 503, 400, 422}) {
                code.set(status);
                var outcome = client.suggestPostDraftWithMedia("校园", List.of(), 3, 1L,
                    PostWritingStyle.NATURAL, List.of("data:image/jpeg;base64,AA=="), Duration.ofSeconds(2));
                assertThat(outcome.succeeded()).isFalse();
                assertThat(LlmGatewayClient.IMAGE_UNSUPPORTED_REASON.equals(outcome.fallbackReason()))
                    .as("HTTP %d", status).isEqualTo(status == 400 || status == 422);
            }
            assertThat(requests).hasValue(9);
        } finally { server.stop(0); }
    }

    @Test
    void malformedImageIsNotAnUnsupportedCapabilityAndEmptyContentIsFailure() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicInteger code = new AtomicInteger(400);
        server.createContext("/v1/chat/completions", e -> respond(e, code.get(),
            code.get() == 400 ? "{\"error\":{\"message\":\"image_url invalid base64\"}}"
                : "{\"choices\":[{\"message\":{\"content\":null}}]}"));
        server.start();
        try {
            var client = client(server, 1);
            var outcome = client.suggestPostDraftWithMedia("校园", List.of(), 3, 1L,
                PostWritingStyle.NATURAL, List.of("data:image/jpeg;base64,AA=="), Duration.ofSeconds(2));
            assertThat(outcome.fallbackReason()).isNotEqualTo(LlmGatewayClient.IMAGE_UNSUPPORTED_REASON);
            code.set(200);
            assertThat(client.generateText("json", "test", Duration.ofSeconds(2), 1L).succeeded()).isFalse();
        } finally { server.stop(0); }
    }

    @Test
    void textAndImagesShareBoundedAdmissionAndReleaseSlotAfterCompletion() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/v1/chat/completions", e -> {
            requests.incrementAndGet(); entered.countDown();
            try { if (!release.await(4, TimeUnit.SECONDS)) throw new java.io.IOException("test deadline"); }
            catch (InterruptedException ex) { Thread.currentThread().interrupt(); throw new java.io.IOException(ex); }
            respond(e, 200, OK);
        });
        server.start();
        var executor = Executors.newSingleThreadExecutor();
        try {
            var client = client(server, 1);
            var first = executor.submit(() -> client.generateText("json", "test", Duration.ofSeconds(5), 1L));
            assertThat(entered.await(2, TimeUnit.SECONDS)).isTrue();
            long start = System.nanoTime();
            for (int i = 0; i < 16; i++) {
                var outcome = client.suggestPostDraftWithMedia("校园", List.of(), 3, 2L,
                    PostWritingStyle.NATURAL, List.of("data:image/jpeg;base64,AA=="), Duration.ofSeconds(5));
                assertThat(outcome.succeeded()).isFalse();
            }
            assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(1));
            assertThat(requests).hasValue(1);
            release.countDown();
            assertThat(first.get(3, TimeUnit.SECONDS).succeeded()).isTrue();
            assertThat(client.generateText("json", "test", Duration.ofSeconds(2), 1L).succeeded()).isTrue();
            assertThat(requests).hasValue(2);
        } finally { release.countDown(); executor.shutdownNow(); server.stop(0); }
    }

    @Test
    void timeoutReleasesAdmissionForTheNextRequest() throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var executor = Executors.newCachedThreadPool();
        server.setExecutor(executor);
        AtomicInteger requests = new AtomicInteger();
        server.createContext("/v1/chat/completions", e -> {
            if (requests.incrementAndGet() == 1) {
                try { Thread.sleep(400); } catch (InterruptedException ex) { Thread.currentThread().interrupt(); }
            }
            try { respond(e, 200, OK); } catch (java.io.IOException ignored) { e.close(); }
        });
        server.start();
        try {
            var client = client(server, 1);
            assertThat(client.generateText("json", "test", Duration.ofMillis(100), 1L).timedOut()).isTrue();
            assertThat(client.generateText("json", "test", Duration.ofSeconds(2), 1L).succeeded()).isTrue();
        } finally { server.stop(0); executor.shutdownNow(); }
    }
}
