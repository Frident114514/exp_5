package edu.szu.moments.content;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import edu.szu.moments.api.ApiFailure;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ModelGenerationServiceTest {
    private HttpServer server;

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void sendsStructuredJsonAndAcceptsValidProviderResponse() throws Exception {
        AtomicReference<String> requestBody = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] response = "{\"choices\":[{\"message\":{\"content\":\"{\\\"tags\\\":[\\\"校园\\\"],\\\"summary\\\":\\\"校园活动摘要\\\"}\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();

        var properties = new ModelGenerationProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1",
                "local-model", "secret-not-in-request", 3000);
        var result = new ModelGenerationService(new ObjectMapper(), properties).generate("校园活动");

        assertThat(result.tags()).containsExactly("校园");
        assertThat(result.summary()).isEqualTo("校园活动摘要");
        assertThat(requestBody.get()).contains("\"response_format\":{\"type\":\"json_object\"}");
        assertThat(requestBody.get()).doesNotContain("secret-not-in-request");
    }

    @Test
    void rejectsInvalidInputBeforeCallingProvider() {
        var properties = new ModelGenerationProperties("http://127.0.0.1:1/v1", "local-model", "", 3000);
        var service = new ModelGenerationService(new ObjectMapper(), properties);

        assertThatThrownBy(() -> service.generate(" "))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("VALIDATION_ERROR"));
        assertThatThrownBy(() -> service.generate("x".repeat(10001)))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("VALIDATION_ERROR"));
    }

    @Test
    void returnsModelUnavailableWhenProviderFailsOrResponseIsInvalid() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] response = "not-json".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();

        var properties = new ModelGenerationProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "local-model", "", 3000);
        var service = new ModelGenerationService(new ObjectMapper(), properties);

        assertThatThrownBy(() -> service.generate("正常正文"))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> {
                    var failure = (ApiFailure) error;
                    assertThat(failure.status().value()).isEqualTo(503);
                    assertThat(failure.code()).isEqualTo("MODEL_UNAVAILABLE");
                });
    }

    @Test
    void rejectsDuplicateModelTagsInsteadOfSilentlyDeduplicating() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] response = "{\"choices\":[{\"message\":{\"content\":\"{\\\"tags\\\":[\\\"校园\\\",\\\"校园\\\"],\\\"summary\\\":\\\"校园活动摘要\\\"}\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();

        var properties = new ModelGenerationProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "local-model", "", 3000);
        var service = new ModelGenerationService(new ObjectMapper(), properties);

        assertThatThrownBy(() -> service.generate("正常正文"))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("MODEL_UNAVAILABLE"));
    }

    @Test
    void rejectsMoreThanFiveModelTags() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] response = "{\"choices\":[{\"message\":{\"content\":\"{\\\"tags\\\":[\\\"校园\\\",\\\"周末\\\",\\\"活动\\\",\\\"朋友\\\",\\\"记录\\\",\\\"第六项\\\"],\\\"summary\\\":\\\"校园活动摘要\\\"}\"}}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, response.length);
            try (var body = exchange.getResponseBody()) {
                body.write(response);
            }
        });
        server.start();

        var properties = new ModelGenerationProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "local-model", "", 3000);
        var service = new ModelGenerationService(new ObjectMapper(), properties);

        assertThatThrownBy(() -> service.generate("正常正文"))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("MODEL_UNAVAILABLE"));
    }

    @Test
    void returnsModelUnavailableWhenNoProviderIsConfigured() {
        var properties = new ModelGenerationProperties("", "", "", 3000);
        var service = new ModelGenerationService(new ObjectMapper(), properties);

        assertThatThrownBy(() -> service.generate("正常正文"))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> assertThat(((ApiFailure) error).code()).isEqualTo("MODEL_UNAVAILABLE"));
    }

    @Test
    void returnsModelUnavailableWhenProviderTimesOut() throws IOException {
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            try {
                Thread.sleep(1500);
                byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(response);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();

        var properties = new ModelGenerationProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "local-model", "", 500);
        var service = new ModelGenerationService(new ObjectMapper(), properties);

        assertThatThrownBy(() -> service.generate("普通正文"))
                .isInstanceOf(ApiFailure.class)
                .satisfies(error -> {
                    var failure = (ApiFailure) error;
                    assertThat(failure.status().value()).isEqualTo(503);
                    assertThat(failure.code()).isEqualTo("MODEL_UNAVAILABLE");
                });
    }

    @Test
    void restoresInterruptFlagWhenProviderRequestIsInterrupted() throws Exception {
        CountDownLatch requestReceived = new CountDownLatch(1);
        server = HttpServer.create(new InetSocketAddress(0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            exchange.getRequestBody().readAllBytes();
            requestReceived.countDown();
            try {
                Thread.sleep(1500);
                byte[] response = "{}".getBytes(StandardCharsets.UTF_8);
                exchange.sendResponseHeaders(200, response.length);
                try (var body = exchange.getResponseBody()) {
                    body.write(response);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            } finally {
                exchange.close();
            }
        });
        server.start();

        var properties = new ModelGenerationProperties(
                "http://127.0.0.1:" + server.getAddress().getPort() + "/v1", "local-model", "", 3000);
        var service = new ModelGenerationService(new ObjectMapper(), properties);
        AtomicReference<String> failureCode = new AtomicReference<>();
        AtomicReference<Boolean> interruptRestored = new AtomicReference<>(false);
        Thread requestThread = new Thread(() -> {
            try {
                service.generate("普通正文");
            } catch (ApiFailure failure) {
                failureCode.set(failure.code());
                interruptRestored.set(Thread.currentThread().isInterrupted());
            }
        });
        requestThread.start();

        assertThat(requestReceived.await(2, TimeUnit.SECONDS)).isTrue();
        requestThread.interrupt();
        requestThread.join(2000);

        assertThat(requestThread.isAlive()).isFalse();
        assertThat(failureCode).hasValue("MODEL_UNAVAILABLE");
        assertThat(interruptRestored).hasValue(true);
    }
}
