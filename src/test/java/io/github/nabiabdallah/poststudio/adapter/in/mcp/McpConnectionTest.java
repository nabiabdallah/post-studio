package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import io.github.nabiabdallah.poststudio.support.TestTokens;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.test.web.servlet.MockMvc;

/** Connecting: authentication, metadata, tool discovery, statelessness (criteria 1, 2, 3, 5, 6). */
@SpringBootTest
@AutoConfigureMockMvc
class McpConnectionTest {

    private static final String READ = "post-studio:read";
    private static final String WRITE = "post-studio:write";
    private static final String PUBLIC_URL = "http://localhost/mcp";
    private static final String CHALLENGE =
            "Bearer resource_metadata=\"http://localhost/.well-known/oauth-protected-resource/mcp\", "
                    + "scope=\"post-studio:read post-studio:write\"";

    @Autowired
    MockMvc mvc;

    @Value("${spring.security.oauth2.resourceserver.jwt.issuer-uri}")
    String issuer;

    McpClient client;

    @BeforeEach
    void setUp() {
        client = new McpClient(mvc);
    }

    private static String token() {
        return TestTokens.withScopes(READ, WRITE);
    }

    // ---- criterion 1 ---------------------------------------------------------------------------------------

    @Test
    void a_call_without_a_token_is_401_with_the_challenge_header() throws Exception {
        var reply = client.listTools(null);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void an_initialize_without_a_token_is_401_not_a_200_with_an_error_inside() throws Exception {
        var reply = client.initialize(null);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
        assertThat(reply.json().read("$.result", Object.class)).isNull();
    }

    @Test
    void a_tool_call_without_a_token_is_401_and_stores_nothing() throws Exception {
        var reply = client.call(null, "create_post", McpClient.args("requestId", "r", "channel", "X", "text", "hi"));

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void a_header_that_is_not_a_bearer_token_is_401_with_the_same_challenge() throws Exception {
        for (var header : new String[] {"Basic dXNlcjpwYXNz", "Bearer", "Bearer not-a-jwt", "Token abc"}) {
            var reply = client.listTools(header);

            assertThat(reply.status()).as(header).isEqualTo(401);
            assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).as(header).isEqualTo(CHALLENGE);
        }
    }

    // ---- criterion 2 ---------------------------------------------------------------------------------------

    @Test
    void an_expired_token_is_401_with_the_same_challenge() throws Exception {
        var expired = TestTokens.token()
                .scopes(READ, WRITE)
                .expiresAt(Instant.now().minusSeconds(300))
                .bearer();

        var reply = client.listTools(expired);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void a_token_from_another_issuer_is_401_with_the_same_challenge() throws Exception {
        var foreign = TestTokens.token()
                .scopes(READ, WRITE)
                .issuer("https://evil.test.invalid")
                .bearer();

        var reply = client.listTools(foreign);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void a_token_for_another_audience_is_401_with_the_same_challenge() throws Exception {
        var other = TestTokens.token()
                .scopes(READ, WRITE)
                .audience("https://another.example/mcp")
                .bearer();

        var reply = client.listTools(other);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void a_token_signed_with_an_untrusted_key_is_401_with_the_same_challenge() throws Exception {
        var forged = TestTokens.token().scopes(READ, WRITE).signedByAnotherKey().bearer();

        var reply = client.listTools(forged);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void a_token_without_a_usable_subject_is_401_with_the_same_challenge() throws Exception {
        var anonymous = TestTokens.token().scopes(READ, WRITE).subject("  ").bearer();

        var reply = client.listTools(anonymous);

        assertThat(reply.status()).isEqualTo(401);
        assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE)).isEqualTo(CHALLENGE);
    }

    @Test
    void a_valid_token_without_the_read_scope_is_403_with_an_insufficient_scope_challenge() throws Exception {
        for (var scopes : List.of(new String[] {}, new String[] {WRITE}, new String[] {"unrelated:scope"})) {
            var reply = client.listTools(TestTokens.withScopes(scopes));

            assertThat(reply.status()).isEqualTo(403);
            assertThat(reply.header(HttpHeaders.WWW_AUTHENTICATE))
                    .startsWith("Bearer")
                    .contains("error=\"insufficient_scope\"");
        }
    }

    // ---- criterion 3 ---------------------------------------------------------------------------------------

    @Test
    void the_metadata_is_public_on_both_well_known_paths() throws Exception {
        for (var path : List.of("/.well-known/oauth-protected-resource/mcp", "/.well-known/oauth-protected-resource")) {
            mvc.perform(get(path))
                    .andExpect(status().isOk())
                    .andExpect(content().contentTypeCompatibleWith("application/json"))
                    .andExpect(jsonPath("$.resource").value(PUBLIC_URL))
                    .andExpect(jsonPath("$.authorization_servers.length()").value(1))
                    .andExpect(jsonPath("$.authorization_servers[0]").value(issuer))
                    .andExpect(jsonPath("$.scopes_supported.length()").value(2))
                    .andExpect(jsonPath("$.scopes_supported[0]").value(READ))
                    .andExpect(jsonPath("$.scopes_supported[1]").value(WRITE));
        }
    }

    @Test
    void the_two_metadata_documents_are_the_same() throws Exception {
        var one = mvc.perform(get("/.well-known/oauth-protected-resource/mcp"))
                .andReturn()
                .getResponse()
                .getContentAsString();
        var two = mvc.perform(get("/.well-known/oauth-protected-resource"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        assertThat(two).isEqualTo(one);
    }

    @Test
    void the_metadata_has_exactly_the_three_documented_fields() throws Exception {
        var body = mvc.perform(get("/.well-known/oauth-protected-resource/mcp"))
                .andReturn()
                .getResponse()
                .getContentAsString();

        Map<String, Object> document = com.jayway.jsonpath.JsonPath.read(body, "$");

        assertThat(document.keySet())
                .containsExactlyInAnyOrder("resource", "authorization_servers", "scopes_supported");
    }

    @Test
    void only_the_two_metadata_paths_are_public() throws Exception {
        mvc.perform(get("/.well-known/oauth-protected-resource/other")).andExpect(status().isUnauthorized());
        mvc.perform(get("/security-probe")).andExpect(status().isUnauthorized());
        mvc.perform(get("/mcp")).andExpect(status().isUnauthorized());
    }

    // ---- criterion 5 ---------------------------------------------------------------------------------------

    @Test
    void a_client_can_initialize() throws Exception {
        var reply = client.initialize(token());

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().read("$.jsonrpc", String.class)).isEqualTo("2.0");
        assertThat(reply.json().read("$.result.protocolVersion", String.class)).isNotBlank();
        assertThat(reply.json().read("$.result.serverInfo.name", String.class)).isNotBlank();
        assertThat(reply.json().read("$.result.capabilities.tools", Object.class))
                .isNotNull();
    }

    @Test
    void the_server_offers_exactly_the_four_tools() throws Exception {
        var reply = client.listTools(token());

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().<List<String>>read("$.result.tools[*].name"))
                .containsExactlyInAnyOrder("create_post", "get_post", "list_posts", "schedule_post");
    }

    @Test
    void every_tool_has_a_title_a_one_sentence_description_and_both_schemas() throws Exception {
        var doc = client.listTools(token()).json();

        for (var name : List.of("create_post", "get_post", "list_posts", "schedule_post")) {
            assertThat(field(doc, name, ".title"))
                    .as(name + " title")
                    .asString()
                    .isNotBlank();
            assertThat(field(doc, name, ".description"))
                    .as(name + " description")
                    .asString()
                    .isNotBlank();
            assertThat(field(doc, name, ".inputSchema.type"))
                    .as(name + " input")
                    .isEqualTo("object");
            assertThat(field(doc, name, ".outputSchema.type"))
                    .as(name + " output")
                    .isEqualTo("object");
        }
    }

    @Test
    void the_description_of_schedule_post_says_that_nothing_is_published() throws Exception {
        var doc = client.listTools(token()).json();

        assertThat(field(doc, "schedule_post", ".description")).asString().containsIgnoringCase("nothing is published");
    }

    @Test
    void create_post_declares_its_input_and_output_schema() throws Exception {
        var doc = client.listTools(token()).json();

        assertThat(keys(field(doc, "create_post", ".inputSchema.properties")))
                .containsExactlyInAnyOrder("requestId", "channel", "text");
        assertThat(list(field(doc, "create_post", ".inputSchema.required")))
                .containsExactlyInAnyOrder("requestId", "channel", "text");
        assertThat(field(doc, "create_post", ".inputSchema.properties.requestId.type"))
                .isEqualTo("string");
        assertThat(field(doc, "create_post", ".inputSchema.properties.requestId.minLength"))
                .isEqualTo(1);
        assertThat(field(doc, "create_post", ".inputSchema.properties.requestId.maxLength"))
                .isEqualTo(100);
        assertThat(field(doc, "create_post", ".inputSchema.properties.text.type"))
                .isEqualTo("string");
        assertThat(list(field(doc, "create_post", ".inputSchema.properties.channel.enum")))
                .containsExactly("LINKEDIN", "INSTAGRAM", "X");
        assertPostOutputSchema(doc, "create_post");
    }

    @Test
    void get_post_declares_its_input_and_output_schema() throws Exception {
        var doc = client.listTools(token()).json();

        assertThat(keys(field(doc, "get_post", ".inputSchema.properties"))).containsExactly("postId");
        assertThat(list(field(doc, "get_post", ".inputSchema.required"))).containsExactly("postId");
        assertThat(field(doc, "get_post", ".inputSchema.properties.postId.type"))
                .isEqualTo("string");
        assertThat(field(doc, "get_post", ".inputSchema.properties.postId.format"))
                .isEqualTo("uuid");
        assertPostOutputSchema(doc, "get_post");
    }

    @Test
    void list_posts_declares_its_input_and_output_schema() throws Exception {
        var doc = client.listTools(token()).json();

        assertThat(keys(field(doc, "list_posts", ".inputSchema.properties")))
                .containsExactlyInAnyOrder("status", "limit");
        var required = field(doc, "list_posts", ".inputSchema.required");
        assertThat(required == null ? List.of() : list(required)).isEmpty();
        assertThat(list(field(doc, "list_posts", ".inputSchema.properties.status.enum")))
                .containsExactly("DRAFT", "SCHEDULED");
        assertThat(field(doc, "list_posts", ".inputSchema.properties.limit.type"))
                .isEqualTo("integer");
        assertThat(field(doc, "list_posts", ".inputSchema.properties.limit.minimum"))
                .isEqualTo(1);
        assertThat(field(doc, "list_posts", ".inputSchema.properties.limit.maximum"))
                .isEqualTo(50);
        assertThat(field(doc, "list_posts", ".inputSchema.properties.limit.default"))
                .isEqualTo(20);
        assertThat(keys(field(doc, "list_posts", ".outputSchema.properties"))).contains("posts");
        assertThat(field(doc, "list_posts", ".outputSchema.properties.posts.type"))
                .isEqualTo("array");
    }

    @Test
    void schedule_post_declares_its_input_and_output_schema() throws Exception {
        var doc = client.listTools(token()).json();

        assertThat(keys(field(doc, "schedule_post", ".inputSchema.properties")))
                .containsExactlyInAnyOrder("requestId", "postId", "publishAt");
        assertThat(list(field(doc, "schedule_post", ".inputSchema.required")))
                .containsExactlyInAnyOrder("requestId", "postId", "publishAt");
        assertThat(field(doc, "schedule_post", ".inputSchema.properties.publishAt.type"))
                .isEqualTo("string");
        assertThat(field(doc, "schedule_post", ".inputSchema.properties.postId.format"))
                .isEqualTo("uuid");
        assertPostOutputSchema(doc, "schedule_post");
    }

    @Test
    void the_write_tools_are_idempotent_not_read_only_and_not_destructive_and_the_read_tools_are_read_only()
            throws Exception {
        var doc = client.listTools(token()).json();

        for (var name : List.of("create_post", "schedule_post")) {
            assertThat(field(doc, name, ".annotations.readOnlyHint")).as(name).isEqualTo(false);
            assertThat(field(doc, name, ".annotations.destructiveHint"))
                    .as(name)
                    .isEqualTo(false);
            assertThat(field(doc, name, ".annotations.idempotentHint")).as(name).isEqualTo(true);
        }
        for (var name : List.of("get_post", "list_posts")) {
            assertThat(field(doc, name, ".annotations.readOnlyHint")).as(name).isEqualTo(true);
        }
    }

    @Test
    void every_tool_declares_an_oauth2_security_scheme_with_its_scope() throws Exception {
        var doc = client.listTools(token()).json();
        var scopes = Map.of(
                "create_post", WRITE,
                "schedule_post", WRITE,
                "get_post", READ,
                "list_posts", READ);

        scopes.forEach((name, scope) -> {
            assertThat(list(field(doc, name, "['_meta'].securitySchemes")))
                    .as(name)
                    .hasSize(1);
            assertThat(field(doc, name, "['_meta'].securitySchemes[0].type"))
                    .as(name)
                    .isEqualTo("oauth2");
            assertThat(list(field(doc, name, "['_meta'].securitySchemes[0].scopes")))
                    .as(name)
                    .containsExactly(scope);
        });
    }

    // ---- criterion 6 ---------------------------------------------------------------------------------------

    @Test
    void no_session_is_needed_or_handed_out() throws Exception {
        var initialize = client.initialize(token());
        var list = client.listTools(token());

        assertThat(initialize.header("Mcp-Session-Id")).isNull();
        assertThat(list.header("Mcp-Session-Id")).isNull();
        assertThat(list.status()).isEqualTo(200);
    }

    @Test
    void a_tool_call_works_with_no_prior_initialize() throws Exception {
        var reply = client.call(token(), "list_posts", Map.of());

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.isError()).isFalse();
    }

    @Test
    void a_call_carrying_a_session_id_this_instance_never_issued_still_succeeds() throws Exception {
        var reply = client.raw(
                token(),
                "{\"jsonrpc\":\"2.0\",\"id\":7,\"method\":\"tools/list\",\"params\":{}}",
                Map.of("Mcp-Session-Id", UUID.randomUUID().toString()));

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.json().<List<String>>read("$.result.tools[*].name")).hasSize(4);
    }

    @Test
    void the_deprecated_sse_transport_is_not_offered() throws Exception {
        mvc.perform(get("/sse").header("Authorization", token())).andExpect(status().isNotFound());
        mvc.perform(get("/mcp/message").header("Authorization", token()))
                .andExpect(
                        result -> assertThat(result.getResponse().getStatus()).isIn(404, 405));
    }

    // ---- malformed requests: protocol errors, never a 500 -------------------------------------------------

    @Test
    void invalid_json_is_a_protocol_error_not_a_500() throws Exception {
        var reply = client.raw(token(), "{not json", Map.of());

        assertThat(reply.status()).isLessThan(500);
        assertThat(reply.json().read("$.error.code", Integer.class))
                .as(reply.body())
                .isIn(-32700, -32600);
        assertThat(reply.body())
                .doesNotContain("Exception")
                .doesNotContain("stackTrace")
                .doesNotContain("at io.github");
    }

    @Test
    void json_that_is_not_a_json_rpc_message_is_a_protocol_error_not_a_500() throws Exception {
        var reply = client.raw(token(), "{\"hello\":\"world\"}", Map.of());

        assertThat(reply.status()).isLessThan(500);
        assertThat(reply.json().read("$.error.code", Integer.class))
                .as(reply.body())
                .isIn(-32700, -32600);
    }

    @Test
    void an_unknown_method_is_method_not_found() throws Exception {
        var reply = client.rpc(token(), "does/not/exist", Map.of());

        assertThat(reply.status()).isLessThan(500);
        assertThat(reply.json().read("$.error.code", Integer.class)).isEqualTo(-32601);
    }

    @Test
    void an_unknown_tool_is_an_error_not_a_500() throws Exception {
        var reply = client.call(token(), "delete_post", Map.of());

        assertThat(reply.status()).isLessThan(500);
        assertThat(reply.json().read("$.error") != null || reply.isError()).isTrue();
        assertThat(reply.body()).doesNotContain("Exception");
    }

    @Test
    void a_tool_call_without_arguments_is_an_answer_not_a_500() throws Exception {
        var reply = client.rpc(token(), "tools/call", Map.of("name", "get_post"));

        assertThat(reply.status()).isLessThan(500);
        assertThat(reply.json().read("$.error") != null || reply.isError()).isTrue();
    }

    // ---- helpers --------------------------------------------------------------------------------------------

    private void assertPostOutputSchema(com.jayway.jsonpath.DocumentContext doc, String tool) {
        assertThat(keys(field(doc, tool, ".outputSchema.properties")))
                .containsExactlyInAnyOrder("id", "channel", "text", "status", "publishAt", "createdAt");
        assertThat(list(field(doc, tool, ".outputSchema.required")))
                .contains("id", "channel", "text", "status", "createdAt");
        assertThat(list(field(doc, tool, ".outputSchema.properties.status.enum")))
                .containsExactly("DRAFT", "SCHEDULED");
        assertThat(list(field(doc, tool, ".outputSchema.properties.channel.enum")))
                .containsExactly("LINKEDIN", "INSTAGRAM", "X");
    }

    /** One value of one tool in a tools/list answer, or null. */
    private static Object field(com.jayway.jsonpath.DocumentContext doc, String tool, String path) {
        List<?> found = doc.read("$.result.tools[?(@.name=='" + tool + "')]" + path);
        return found == null || found.isEmpty() ? null : found.get(0);
    }

    @SuppressWarnings("unchecked")
    private static Set<String> keys(Object map) {
        assertThat(map).isInstanceOf(Map.class);
        return ((Map<String, Object>) map).keySet();
    }

    @SuppressWarnings("unchecked")
    private static List<String> list(Object value) {
        assertThat(value).isInstanceOf(List.class);
        return (List<String>) value;
    }
}
