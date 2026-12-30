package io.github.nabiabdallah.poststudio.support;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import io.github.nabiabdallah.poststudio.Application;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.io.support.SpringFactoriesLoader;

/**
 * Criterion 4: the service refuses to start without a public MCP URL, with a blank one, or with one that is not
 * https (plain http only to localhost, 127.x and [::1]). Started by hand like {@link StartupGuardsTest}, without
 * the test initializer (it would set the URL), so the issuer is given as an argument.
 */
class PublicMcpUrlGuardTest {

    private static final String ISSUER = "--spring.security.oauth2.resourceserver.jwt.issuer-uri=https://idp.invalid";

    private static List<ApplicationContextInitializer<?>> initializersWithoutTestIssuer() {
        var all = new ArrayList<ApplicationContextInitializer<?>>();
        for (var initializer : SpringFactoriesLoader.loadFactories(
                ApplicationContextInitializer.class, PublicMcpUrlGuardTest.class.getClassLoader())) {
            if (!(initializer instanceof TestJwtInitializer)) {
                all.add(initializer);
            }
        }
        return all;
    }

    private static void start(String... extraArgs) {
        var args = new ArrayList<>(List.of("--server.port=0", "--spring.main.banner-mode=off", ISSUER));
        args.addAll(List.of(extraArgs));
        var app = new SpringApplication(Application.class);
        app.setInitializers(initializersWithoutTestIssuer());
        ConfigurableApplicationContext ctx = null;
        try {
            ctx = IsolatedBootLogging.run(() -> app.run(args.toArray(String[]::new)));
        } finally {
            if (ctx != null) {
                ctx.close();
            }
        }
    }

    private static String chainOf(Throwable e) {
        var chain = new StringBuilder();
        for (Throwable t = e; t != null; t = t.getCause()) {
            chain.append(t.getMessage()).append('\n');
        }
        return chain.toString();
    }

    private static void assumeNoPublicUrlInTheEnvironment() {
        assumeTrue(System.getenv("PUBLIC_MCP_URL") == null, "PUBLIC_MCP_URL is set in this environment");
        assumeTrue(System.getProperty("PUBLIC_MCP_URL") == null, "PUBLIC_MCP_URL is set as a system property");
    }

    @Test
    void does_not_start_without_a_public_url_and_the_error_names_it() {
        assumeNoPublicUrlInTheEnvironment();

        assertThatThrownBy(() -> start()).satisfies(e -> assertThat(chainOf(e)).contains("PUBLIC_MCP_URL"));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void does_not_start_with_a_blank_public_url(String url) {
        assertThatThrownBy(() -> start("--poststudio.mcp.public-url=" + url))
                .satisfies(e -> assertThat(chainOf(e)).contains("PUBLIC_MCP_URL"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://user:s3cret@mcp.example.com/mcp",
                "https://mcp.example.com/mcp?token=abc",
                "https://mcp.example.com/mcp#fragment"
            })
    void does_not_start_with_credentials_a_query_or_a_fragment_in_the_public_url(String url) {
        assertThatThrownBy(() -> start("--poststudio.mcp.public-url=" + url))
                .satisfies(
                        e -> assertThat(chainOf(e)).contains("PUBLIC_MCP_URL").doesNotContain("s3cret"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "http://mcp.example.com/mcp",
                "http://localhost.example.com/mcp",
                "http://127.0.0.1.example.com/mcp",
                "http://10.0.0.5:8080/mcp",
                "ftp://mcp.example.com/mcp",
                "mcp.example.com/mcp",
                "/mcp",
                "not a url",
                "https://",
            })
    void does_not_start_with_a_public_url_that_is_not_https_or_not_a_url(String url) {
        assertThatThrownBy(() -> start("--poststudio.mcp.public-url=" + url))
                .satisfies(e -> assertThat(chainOf(e)).contains("PUBLIC_MCP_URL"));
    }

    @Test
    void the_error_does_not_echo_credentials_in_the_url() {
        assertThatThrownBy(() -> start("--poststudio.mcp.public-url=http://user:s3cret@mcp.example.com/mcp"))
                .satisfies(
                        e -> assertThat(chainOf(e)).contains("PUBLIC_MCP_URL").doesNotContain("s3cret"));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "https://mcp.example.com/mcp",
                "https://abc.ngrok.example/mcp",
                "http://localhost:8080/mcp",
                "http://localhost/mcp",
                "http://127.0.0.1:8080/mcp",
                "http://127.0.0.2/mcp",
                "http://[::1]:8080/mcp",
            })
    void starts_with_an_https_url_or_a_plain_http_url_to_localhost(String url) {
        assertThatCode(() -> start("--poststudio.mcp.public-url=" + url)).doesNotThrowAnyException();
    }
}
