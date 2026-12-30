package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import io.github.nabiabdallah.poststudio.support.TestTokens;
import io.micrometer.core.instrument.MeterRegistry;
import io.opentelemetry.sdk.testing.exporter.InMemorySpanExporter;
import io.opentelemetry.sdk.trace.SdkTracerProvider;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics;
import org.springframework.boot.micrometer.tracing.test.autoconfigure.AutoConfigureTracing;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Criterion 24: after successful and failed calls, no log line, meter, Prometheus line or span contains a token,
 * the caller's subject, the post text or a post id. Real HTTP on a random port, so the whole filter chain,
 * the observation instrumentation and the logging run as in production.
 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = "management.tracing.sampling.probability=1.0")
@AutoConfigureMetrics
@AutoConfigureTracing
@ExtendWith(OutputCaptureExtension.class)
class McpPrivacyTest {

    @TestConfiguration
    static class Exporter {
        @Bean
        InMemorySpanExporter inMemorySpanExporter() {
            return InMemorySpanExporter.create();
        }
    }

    @LocalServerPort
    int port;

    @LocalManagementPort
    int managementPort;

    @Autowired
    InMemorySpanExporter spans;

    @Autowired
    SdkTracerProvider tracerProvider;

    @Autowired
    MeterRegistry meters;

    @Autowired
    JdbcClient jdbc;

    final HttpClient http = HttpClient.newHttpClient();

    @Test
    void logs_meters_and_spans_contain_no_token_subject_post_text_or_post_id(CapturedOutput output) throws Exception {
        var subject = "privacy-subject-" + UUID.randomUUID();
        var text = "SECRET-POST-TEXT-" + UUID.randomUUID();
        var bearer = TestTokens.token()
                .subject(subject)
                .scopes("post-studio:read", "post-studio:write")
                .bearer();
        var readOnly =
                TestTokens.token().subject(subject).scopes("post-studio:read").bearer();
        var expired = TestTokens.token()
                .subject(subject)
                .scopes("post-studio:read", "post-studio:write")
                .expiresAt(Instant.now().minusSeconds(300))
                .bearer();
        spans.reset();
        var calls = 0;
        try {
            // successful calls
            var created = call(
                    bearer, "create_post", "{\"requestId\":\"req-1\",\"channel\":\"X\",\"text\":\"" + text + "\"}");
            calls++;
            var postId = com.jayway.jsonpath.JsonPath.<String>read(created, "$.result.structuredContent.id");
            call(bearer, "get_post", "{\"postId\":\"" + postId + "\"}");
            call(bearer, "list_posts", "{}");
            call(
                    bearer,
                    "schedule_post",
                    "{\"requestId\":\"req-2\",\"postId\":\"" + postId + "\",\"publishAt\":\"2099-01-01T00:00:00Z\"}");
            calls += 3;
            // failed calls: invalid input carrying the text, reused request id, unknown post, wrong scope, bad tokens
            call(
                    bearer,
                    "create_post",
                    "{\"requestId\":\"req-3\",\"channel\":\"X\",\"text\":\"" + text + "x".repeat(300) + "\"}");
            call(
                    bearer,
                    "create_post",
                    "{\"requestId\":\"req-1\",\"channel\":\"X\",\"text\":\"" + text + " changed\"}");
            call(bearer, "get_post", "{\"postId\":\"" + UUID.randomUUID() + "\"}");
            call(readOnly, "create_post", "{\"requestId\":\"req-4\",\"channel\":\"X\",\"text\":\"" + text + "\"}");
            call(expired, "list_posts", "{}");
            call(null, "list_posts", "{}");
            calls += 6;
            // malformed requests carrying the text: the library must not write the body to the log, and the client
            // sees a protocol error without class names
            var clientAnswers = new ArrayList<String>();
            clientAnswers.add(raw(bearer, "{\"jsonrpc\":\"2.0\",\"params\":{\"text\":\"" + text + "\"}}"));
            clientAnswers.add(raw(bearer, "{" + text));
            clientAnswers.add(raw(
                    bearer,
                    "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"create_post\","
                            + "\"arguments\":\"" + text + "\"}}"));
            assertThat(String.join("\n", clientAnswers))
                    .as("answers to malformed requests")
                    .doesNotContain("java.")
                    .doesNotContain("Exception")
                    .doesNotContain("stackTrace")
                    .doesNotContain("SECRET-POST-TEXT");

            var seen = new ArrayList<String>();
            seen.add(output.getAll());
            meters.getMeters().forEach(m -> {
                seen.add(m.getId().getName());
                m.getId().getTags().forEach(t -> seen.add(t.getKey() + "=" + t.getValue()));
            });
            seen.add(prometheus());
            int expectedSpans = calls;
            await().atMost(Duration.ofSeconds(10)).until(() -> {
                tracerProvider.forceFlush().join(1, TimeUnit.SECONDS);
                return spans.getFinishedSpanItems().size() >= expectedSpans;
            });
            spans.getFinishedSpanItems().forEach(span -> {
                seen.add(span.getName());
                span.getAttributes().forEach((key, value) -> seen.add(key.getKey() + "=" + value));
                span.getEvents().forEach(e -> {
                    seen.add(e.getName());
                    e.getAttributes().forEach((key, value) -> seen.add(key.getKey() + "=" + value));
                });
            });

            var everything = String.join("\n", seen);
            assertThat(everything)
                    .as("logs, meters and spans")
                    .doesNotContain(bearer.substring("Bearer ".length()))
                    .doesNotContain(readOnly.substring("Bearer ".length()))
                    .doesNotContain(expired.substring("Bearer ".length()))
                    .doesNotContain(subject)
                    .doesNotContain("SECRET-POST-TEXT")
                    .doesNotContain(postId);
            assertThat(everything).as("the calls really were observed").contains("/mcp");
        } finally {
            jdbc.sql("delete from posts where owner = :o").param("o", subject).update();
            jdbc.sql("delete from post_requests where owner = :o")
                    .param("o", subject)
                    .update();
        }
    }

    private String raw(String authorization, String body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .header("Authorization", authorization)
                .POST(HttpRequest.BodyPublishers.ofString(body));
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString()).body();
    }

    private String call(String authorization, String tool, String arguments) throws Exception {
        var body = "{\"jsonrpc\":\"2.0\",\"id\":1,\"method\":\"tools/call\",\"params\":{\"name\":\"" + tool
                + "\",\"arguments\":" + arguments + "}}";
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json, text/event-stream")
                .POST(HttpRequest.BodyPublishers.ofString(body));
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        var response = http.send(request.build(), HttpResponse.BodyHandlers.ofString());
        var payload = response.body();
        for (var line : payload.split("\\R")) { // an SSE-framed answer carries the JSON in its data: line
            if (line.startsWith("data:")) {
                return line.substring(5).strip();
            }
        }
        return payload;
    }

    private String prometheus() throws Exception {
        var request = HttpRequest.newBuilder(URI.create("http://localhost:" + managementPort + "/actuator/prometheus"))
                .GET()
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString()).body();
    }
}
