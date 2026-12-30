package io.github.nabiabdallah.poststudio.config;

import io.github.nabiabdallah.poststudio.adapter.in.mcp.McpAuthenticationEntryPoint;
import io.github.nabiabdallah.poststudio.adapter.in.mcp.McpErrorSerializer;
import io.github.nabiabdallah.poststudio.adapter.in.mcp.PostTools;
import io.github.nabiabdallah.poststudio.adapter.in.mcp.ResourceMetadata;
import io.github.nabiabdallah.poststudio.adapter.in.mcp.SecurityContextExtractor;
import io.github.nabiabdallah.poststudio.adapter.out.persistence.JdbcPostRepository;
import io.github.nabiabdallah.poststudio.application.CreatePostService;
import io.github.nabiabdallah.poststudio.application.GetPostService;
import io.github.nabiabdallah.poststudio.application.ListPostsService;
import io.github.nabiabdallah.poststudio.application.SchedulePostService;
import io.github.nabiabdallah.poststudio.application.port.in.CreatePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.GetPostUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.ListPostsUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpError;
import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.util.List;
import org.springframework.ai.mcp.customizer.McpServerCustomizer;
import org.springframework.ai.mcp.server.webmvc.transport.WebMvcStatelessServerTransport;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.security.oauth2.server.resource.autoconfigure.OAuth2ResourceServerProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JacksonModule;
import tools.jackson.databind.module.SimpleModule;

/** Wires the posts use cases, the MCP tools and the OAuth metadata (spec 0001). */
@Configuration
public class McpConfig {

    @Bean
    ResourceMetadata resourceMetadata(
            @Value("${poststudio.mcp.public-url:}") String publicUrl, OAuth2ResourceServerProperties resourceServer) {
        requirePublicUrl(publicUrl);
        return new ResourceMetadata(publicUrl, resourceServer.getJwt().getIssuerUri());
    }

    /** Malformed requests answer with the JSON-RPC error object, not a serialized exception. */
    @Bean
    JacksonModule mcpErrorModule() {
        return new SimpleModule("mcp-error").addSerializer(McpError.class, new McpErrorSerializer());
    }

    @Bean
    McpAuthenticationEntryPoint mcpAuthenticationEntryPoint(ResourceMetadata metadata) {
        return new McpAuthenticationEntryPoint(metadata);
    }

    @Bean
    Clock clock() {
        return Clock.systemUTC();
    }

    @Bean
    PostRepository postRepository(JdbcClient jdbc) {
        return new JdbcPostRepository(jdbc);
    }

    @Bean
    CreatePostUseCase createPostUseCase(PostRepository posts, Clock clock, PlatformTransactionManager tx) {
        return TransactionalUseCases.wrap(CreatePostUseCase.class, new CreatePostService(posts, clock), tx);
    }

    @Bean
    GetPostUseCase getPostUseCase(PostRepository posts, PlatformTransactionManager tx) {
        return TransactionalUseCases.wrap(GetPostUseCase.class, new GetPostService(posts), tx);
    }

    @Bean
    ListPostsUseCase listPostsUseCase(PostRepository posts, PlatformTransactionManager tx) {
        return TransactionalUseCases.wrap(ListPostsUseCase.class, new ListPostsService(posts), tx);
    }

    @Bean
    SchedulePostUseCase schedulePostUseCase(PostRepository posts, Clock clock, PlatformTransactionManager tx) {
        return TransactionalUseCases.wrap(SchedulePostUseCase.class, new SchedulePostService(posts, clock), tx);
    }

    @Bean
    List<SyncToolSpecification> postToolSpecifications(
            CreatePostUseCase create,
            GetPostUseCase get,
            ListPostsUseCase list,
            SchedulePostUseCase schedule,
            ResourceMetadata metadata) {
        return new PostTools(create, get, list, schedule, metadata).specifications();
    }

    /** The tools learn who is calling from the authenticated request, not from anything the client sends. */
    @Bean
    McpServerCustomizer<WebMvcStatelessServerTransport.Builder> mcpCallerContext() {
        return builder -> builder.contextExtractor(new SecurityContextExtractor());
    }

    /**
     * The SDK's own input validation answers with a plain-text error. The tools read their arguments strictly and
     * answer INVALID_INPUT with {code, message} (spec 0001), after the scope check.
     */
    @Bean
    McpServerCustomizer<McpServer.StatelessSyncSpecification> mcpOwnInputValidation() {
        return server -> server.validateToolInputs(false);
    }

    /** The URL a person types into Claude or ChatGPT: https, or http to localhost only. Blank: no start. */
    private static void requirePublicUrl(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalStateException("PUBLIC_MCP_URL is blank: refusing to start");
        }
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException e) {
            throw new IllegalStateException("PUBLIC_MCP_URL is not a valid URI. Refusing to start");
        }
        if (uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null) {
            // It is published in the metadata and in every 401 header: no credentials, query or fragment.
            throw new IllegalStateException(
                    "PUBLIC_MCP_URL must not contain credentials, a query or a fragment." + " Refusing to start");
        }
        if (!SecurityConfig.isHttpsOrLoopback(uri)) {
            throw new IllegalStateException(
                    "PUBLIC_MCP_URL must use https (plain http only to localhost, 127.x.y.z or [::1]). Refusing to start");
        }
    }
}
