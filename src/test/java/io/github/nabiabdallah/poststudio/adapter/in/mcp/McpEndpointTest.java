package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import static io.github.nabiabdallah.poststudio.adapter.in.mcp.McpClient.args;
import static org.assertj.core.api.Assertions.assertThat;

import io.github.nabiabdallah.poststudio.adapter.in.mcp.McpClient.Reply;
import io.github.nabiabdallah.poststudio.support.TestTokens;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The four tools through the real MCP endpoint, real signed tokens and the embedded Postgres (criteria 7 to 23).
 * Every test uses its own caller subjects, so tests never depend on each other's data; the rows are removed
 * afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
class McpEndpointTest {

    private static final String READ = "post-studio:read";
    private static final String WRITE = "post-studio:write";
    private static final String FUTURE = "2099-01-01T10:00:00+02:00";
    private static final String FUTURE_UTC = "2099-01-01T08:00:00Z";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    McpClient client;

    final String aliceSubject = "alice-" + UUID.randomUUID();
    final String bobSubject = "bob-" + UUID.randomUUID();
    final String alice =
            TestTokens.token().subject(aliceSubject).scopes(READ, WRITE).bearer();
    final String bob =
            TestTokens.token().subject(bobSubject).scopes(READ, WRITE).bearer();
    final String aliceReadOnly =
            TestTokens.token().subject(aliceSubject).scopes(READ).bearer();

    @BeforeEach
    void setUp() {
        client = new McpClient(mvc);
    }

    @AfterEach
    void cleanUp() {
        for (var subject : List.of(aliceSubject, bobSubject)) {
            jdbc.sql("delete from posts where owner = :o").param("o", subject).update();
            jdbc.sql("delete from post_requests where owner = :o")
                    .param("o", subject)
                    .update();
        }
    }

    // ---- helpers -------------------------------------------------------------------------------------------

    private Reply create(String token, String requestId, String channel, String text) throws Exception {
        return client.call(token, "create_post", args("requestId", requestId, "channel", channel, "text", text));
    }

    private String createdId(String token, String requestId, String text) throws Exception {
        var reply = create(token, requestId, "LINKEDIN", text);
        assertThat(reply.isError()).as(String.valueOf(reply.body())).isFalse();
        return (String) reply.field("id");
    }

    private Reply schedule(String token, String requestId, String postId, String publishAt) throws Exception {
        return client.call(
                token, "schedule_post", args("requestId", requestId, "postId", postId, "publishAt", publishAt));
    }

    private Reply get(String token, String postId) throws Exception {
        return client.call(token, "get_post", args("postId", postId));
    }

    private int rows(String table, String subject) {
        return jdbc.sql("select count(*) from " + table + " where owner = :o")
                .param("o", subject)
                .query(Integer.class)
                .single();
    }

    private void assertToolError(Reply reply, String code) {
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.isError()).as(reply.body()).isTrue();
        assertThat(reply.code()).isEqualTo(code);
        assertThat(reply.message()).isNotBlank();
        assertThat(reply.text()).isNotBlank();
        assertThat(reply.body()).doesNotContain("Exception").doesNotContain("\tat ");
    }

    // ---- criterion 7 ----------------------------------------------------------------------------------------

    @Test
    void create_post_stores_and_returns_a_draft_owned_by_the_caller() throws Exception {
        var reply = create(alice, "req-1", "LINKEDIN", "Hello LinkedIn");

        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.isError()).isFalse();
        assertThat((String) reply.field("id"))
                .satisfies(id -> assertThat(UUID.fromString(id)).isNotNull());
        assertThat(reply.field("channel")).isEqualTo("LINKEDIN");
        assertThat(reply.field("text")).isEqualTo("Hello LinkedIn");
        assertThat(reply.field("status")).isEqualTo("DRAFT");
        assertThat(reply.field("publishAt")).isNull();
        assertThat(Instant.parse((String) reply.field("createdAt")))
                .isBefore(Instant.now().plusSeconds(5));
        assertThat(reply.text())
                .as("short readable text next to the structured content")
                .isNotBlank();
        assertThat(rows("posts", aliceSubject)).isEqualTo(1);
        assertThat(rows("posts", bobSubject)).isZero();
    }

    @Test
    void a_created_post_can_be_read_back_by_its_owner() throws Exception {
        var id = createdId(alice, "req-1", "Round trip");

        var reply = get(alice, id);

        assertThat(reply.isError()).isFalse();
        assertThat(reply.field("id")).isEqualTo(id);
        assertThat(reply.field("text")).isEqualTo("Round trip");
        assertThat(reply.field("status")).isEqualTo("DRAFT");
    }

    @Test
    void text_with_unicode_and_line_breaks_is_stored_unchanged() throws Exception {
        var text = "Line one\n\nLine éè 😀 \"quoted\"";

        var reply = create(alice, "req-1", "X", text);

        assertThat(reply.field("text")).isEqualTo(text);
    }

    @Test
    void every_tool_sends_the_full_result_as_text_too_for_apps_that_read_only_text() throws Exception {
        var created = create(alice, "req-1", "LINKEDIN", "Text only \"quoted\"");
        var id = (String) created.field("id");
        var scheduled = schedule(alice, "req-2", id, "2090-01-01T09:00:00Z");

        for (var reply : List.of(created, scheduled, get(alice, id), client.call(alice, "list_posts", args()))) {
            assertThat(reply.structured()).isNotNull();
            assertThat(reply.textAsJson()).as(reply.body()).isEqualTo(reply.structured());
        }
    }

    // ---- criterion 8 ----------------------------------------------------------------------------------------

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void text_exactly_at_the_channel_limit_is_stored(String channel, int max) throws Exception {
        var reply = create(alice, "req-1", channel, "a".repeat(max));

        assertThat(reply.isError()).as(reply.body()).isFalse();
        assertThat((String) reply.field("text")).hasSize(max);
        assertThat(rows("posts", aliceSubject)).isEqualTo(1);
    }

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void one_character_more_than_the_channel_limit_is_invalid_input(String channel, int max) throws Exception {
        var reply = create(alice, "req-1", channel, "a".repeat(max + 1));

        assertToolError(reply, "INVALID_INPUT");
        assertThat(rows("posts", aliceSubject)).isZero();
    }

    // ---- criterion 9 ----------------------------------------------------------------------------------------

    static Stream<Arguments> invalidCreateInputs() {
        return Stream.of(
                Arguments.of("blank text", args("requestId", "r", "channel", "X", "text", "   ")),
                Arguments.of("empty text", args("requestId", "r", "channel", "X", "text", "")),
                Arguments.of("missing text", args("requestId", "r", "channel", "X")),
                Arguments.of("null text", args("requestId", "r", "channel", "X", "text", null)),
                Arguments.of("unknown channel", args("requestId", "r", "channel", "FACEBOOK", "text", "hi")),
                Arguments.of("lower case channel", args("requestId", "r", "channel", "x", "text", "hi")),
                Arguments.of("missing channel", args("requestId", "r", "text", "hi")),
                Arguments.of("missing requestId", args("channel", "X", "text", "hi")),
                Arguments.of("blank requestId", args("requestId", " ", "channel", "X", "text", "hi")),
                Arguments.of("empty requestId", args("requestId", "", "channel", "X", "text", "hi")),
                Arguments.of(
                        "requestId of 101 characters",
                        args("requestId", "r".repeat(101), "channel", "X", "text", "hi")),
                Arguments.of("requestId of the wrong type", args("requestId", 42, "channel", "X", "text", "hi")),
                Arguments.of("channel of the wrong type", args("requestId", "r", "channel", 5, "text", "hi")),
                Arguments.of("text of the wrong type", args("requestId", "r", "channel", "X", "text", List.of("hi"))),
                Arguments.of("nothing at all", args()));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidCreateInputs")
    void create_post_with_invalid_input_is_refused_and_stores_nothing(String why, Map<String, Object> arguments)
            throws Exception {
        var reply = client.call(alice, "create_post", arguments);

        assertToolError(reply, "INVALID_INPUT");
        assertThat(rows("posts", aliceSubject)).as(why).isZero();
        assertThat(rows("post_requests", aliceSubject)).as(why).isZero();
    }

    @Test
    void a_requestId_of_100_characters_is_accepted() throws Exception {
        var reply = create(alice, "r".repeat(100), "X", "hi");

        assertThat(reply.isError()).as(reply.body()).isFalse();
    }

    // ---- criteria 10 to 13 ---------------------------------------------------------------------------------

    @Test
    void the_same_caller_requestId_and_input_again_returns_the_original_and_stores_one() throws Exception {
        var first = create(alice, "req-1", "X", "Hello");

        var again = create(alice, "req-1", "X", "Hello");

        assertThat(again.isError()).isFalse();
        assertThat(again.field("id")).isEqualTo(first.field("id"));
        assertThat(again.field("createdAt")).isEqualTo(first.field("createdAt"));
        assertThat(rows("posts", aliceSubject)).isEqualTo(1);
    }

    @Test
    void the_same_requestId_with_different_input_is_request_id_reused() throws Exception {
        create(alice, "req-1", "X", "Hello");

        var other = create(alice, "req-1", "X", "Something else");

        assertToolError(other, "REQUEST_ID_REUSED");
        assertThat(other.body()).doesNotContain("Something else").doesNotContain("req-1");
        assertThat(rows("posts", aliceSubject)).isEqualTo(1);
    }

    @Test
    void another_caller_using_the_same_requestId_gets_a_separate_post() throws Exception {
        var alices = create(alice, "req-1", "X", "Hello");

        var bobs = create(bob, "req-1", "X", "Hello");

        assertThat(bobs.isError()).isFalse();
        assertThat(bobs.field("id")).isNotEqualTo(alices.field("id"));
        assertThat(rows("posts", aliceSubject)).isEqualTo(1);
        assertThat(rows("posts", bobSubject)).isEqualTo(1);
    }

    @Test
    void another_caller_with_the_same_requestId_and_different_input_is_not_refused() throws Exception {
        create(alice, "req-1", "X", "Hello");

        var bobs = create(bob, "req-1", "LINKEDIN", "A different post");

        assertThat(bobs.isError()).isFalse();
    }

    @Test
    void two_identical_creates_at_the_same_moment_store_one_post_and_both_get_it() throws Exception {
        // The overlap is forced at the database level in JdbcPostConcurrencyTest; here the whole stack is exercised.
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> create(alice, "req-1", "X", "Hello"));
            var two = pool.submit(() -> create(alice, "req-1", "X", "Hello"));

            var first = one.get(30, TimeUnit.SECONDS);
            var second = two.get(30, TimeUnit.SECONDS);

            assertThat(first.isError()).as(first.body()).isFalse();
            assertThat(second.isError()).as(second.body()).isFalse();
            assertThat(second.field("id")).isEqualTo(first.field("id"));
            assertThat(rows("posts", aliceSubject)).isEqualTo(1);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- criteria 14, 15 ------------------------------------------------------------------------------------

    @Test
    void get_post_returns_the_callers_own_post() throws Exception {
        var id = createdId(alice, "req-1", "Mine");

        var reply = get(alice, id);

        assertThat(reply.isError()).isFalse();
        assertThat(reply.field("id")).isEqualTo(id);
        assertThat(reply.field("channel")).isEqualTo("LINKEDIN");
        assertThat(reply.field("text")).isEqualTo("Mine");
        assertThat(reply.field("status")).isEqualTo("DRAFT");
        assertThat(reply.field("publishAt")).isNull();
        assertThat(reply.field("createdAt")).isNotNull();
        assertThat(reply.text()).isNotBlank();
    }

    @Test
    void get_post_of_an_unknown_id_is_post_not_found() throws Exception {
        assertToolError(get(alice, UUID.randomUUID().toString()), "POST_NOT_FOUND");
    }

    @Test
    void get_post_of_another_callers_post_answers_exactly_like_an_unknown_id() throws Exception {
        var alicesId = createdId(alice, "req-1", "Private words");

        var intruder = get(bob, alicesId);
        var unknown = get(bob, UUID.randomUUID().toString());

        assertToolError(intruder, "POST_NOT_FOUND");
        assertToolError(unknown, "POST_NOT_FOUND");
        assertThat(intruder.result()).isEqualTo(unknown.result());
        assertThat(intruder.body()).doesNotContain("Private words").doesNotContain(alicesId);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            not-a-uuid
            12345
            ''
            00000000-0000-0000-0000-00000000000Z
            """)
    void get_post_with_an_id_that_is_not_a_uuid_is_invalid_input(String postId) throws Exception {
        assertToolError(get(alice, postId), "INVALID_INPUT");
    }

    @Test
    void get_post_without_a_post_id_is_invalid_input() throws Exception {
        assertToolError(client.call(alice, "get_post", args()), "INVALID_INPUT");
    }

    // ---- criteria 16, 17 ------------------------------------------------------------------------------------

    @Test
    void list_posts_returns_only_the_callers_posts_newest_first() throws Exception {
        var first = createdId(alice, "req-1", "one");
        var second = createdId(alice, "req-2", "two");
        var third = createdId(alice, "req-3", "three");
        var bobs = createdId(bob, "req-1", "bobs");

        var alices = client.call(alice, "list_posts", args());
        var bobsList = client.call(bob, "list_posts", args());

        assertThat(alices.isError()).isFalse();
        assertThat(alices.json().<List<String>>read("$.result.structuredContent.posts[*].id"))
                .containsExactly(third, second, first);
        assertThat(bobsList.json().<List<String>>read("$.result.structuredContent.posts[*].id"))
                .containsExactly(bobs);
        assertThat(alices.text()).isNotBlank();
    }

    @Test
    void list_posts_of_a_caller_without_posts_is_an_empty_list() throws Exception {
        var reply = client.call(alice, "list_posts", args());

        assertThat(reply.isError()).isFalse();
        assertThat(reply.json().<List<?>>read("$.result.structuredContent.posts"))
                .isEmpty();
    }

    @Test
    void list_posts_respects_the_status_filter() throws Exception {
        var draft = createdId(alice, "req-1", "draft");
        var toSchedule = createdId(alice, "req-2", "scheduled");
        assertThat(schedule(alice, "req-3", toSchedule, FUTURE).isError()).isFalse();

        var drafts = client.call(alice, "list_posts", args("status", "DRAFT"));
        var scheduled = client.call(alice, "list_posts", args("status", "SCHEDULED"));

        assertThat(drafts.json().<List<String>>read("$.result.structuredContent.posts[*].id"))
                .containsExactly(draft);
        assertThat(scheduled.json().<List<String>>read("$.result.structuredContent.posts[*].id"))
                .containsExactly(toSchedule);
    }

    @Test
    void list_posts_respects_the_limit_and_keeps_the_newest() throws Exception {
        createdId(alice, "req-1", "one");
        var second = createdId(alice, "req-2", "two");
        var third = createdId(alice, "req-3", "three");

        var two = client.call(alice, "list_posts", args("limit", 2));
        var one = client.call(alice, "list_posts", args("limit", 1));

        assertThat(two.json().<List<String>>read("$.result.structuredContent.posts[*].id"))
                .containsExactly(third, second);
        assertThat(one.json().<List<String>>read("$.result.structuredContent.posts[*].id"))
                .containsExactly(third);
    }

    @Test
    void list_posts_accepts_the_limits_1_and_50() throws Exception {
        createdId(alice, "req-1", "one");

        assertThat(client.call(alice, "list_posts", args("limit", 1)).isError()).isFalse();
        assertThat(client.call(alice, "list_posts", args("limit", 50)).isError())
                .isFalse();
    }

    @ParameterizedTest
    @MethodSource("invalidListInputs")
    void list_posts_with_a_limit_or_status_out_of_range_is_invalid_input(Map<String, Object> arguments)
            throws Exception {
        assertToolError(client.call(alice, "list_posts", arguments), "INVALID_INPUT");
    }

    static Stream<Map<String, Object>> invalidListInputs() {
        return Stream.of(
                args("limit", 0),
                args("limit", -1),
                args("limit", 51),
                args("limit", 100000),
                args("limit", "ten"),
                args("limit", 1.5),
                args("status", "PUBLISHED"),
                args("status", "draft"),
                args("status", 3));
    }

    // ---- criteria 18 to 20 ----------------------------------------------------------------------------------

    @Test
    void schedule_post_makes_a_draft_scheduled_with_the_date_in_utc() throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        var reply = schedule(alice, "req-2", id, FUTURE);

        assertThat(reply.isError()).as(reply.body()).isFalse();
        assertThat(reply.field("id")).isEqualTo(id);
        assertThat(reply.field("status")).isEqualTo("SCHEDULED");
        assertThat(reply.field("publishAt")).isEqualTo(FUTURE_UTC);
        assertThat(reply.field("text")).isEqualTo("Soon");
        assertThat(get(alice, id).field("publishAt")).isEqualTo(FUTURE_UTC);
        assertThat(get(alice, id).field("status")).isEqualTo("SCHEDULED");
    }

    @Test
    void a_date_with_z_as_the_offset_is_accepted() throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        var reply = schedule(alice, "req-2", id, "2099-06-01T12:30:00Z");

        assertThat(reply.field("publishAt")).isEqualTo("2099-06-01T12:30:00Z");
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
            2000-01-01T00:00:00Z
            1970-01-01T00:00:00+00:00
            2099-01-01T10:00:00
            2099-01-01
            tomorrow
            not a date
            ''
            """)
    void a_date_in_the_past_or_without_an_offset_or_garbage_is_invalid_input_and_the_post_is_unchanged(String publishAt)
            throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        var reply = schedule(alice, "req-2", id, publishAt);

        assertToolError(reply, "INVALID_INPUT");
        var after = get(alice, id);
        assertThat(after.field("status")).isEqualTo("DRAFT");
        assertThat(after.field("publishAt")).isNull();
    }

    @Test
    void a_date_just_now_or_earlier_is_not_in_the_future() throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        var reply = schedule(alice, "req-2", id, Instant.now().minusSeconds(1).toString());

        assertToolError(reply, "INVALID_INPUT");
    }

    @Test
    void schedule_post_without_a_date_or_with_a_number_is_invalid_input() throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        assertToolError(client.call(alice, "schedule_post", args("requestId", "r", "postId", id)), "INVALID_INPUT");
        assertToolError(
                client.call(alice, "schedule_post", args("requestId", "r", "postId", id, "publishAt", 4102444800L)),
                "INVALID_INPUT");
        assertToolError(client.call(alice, "schedule_post", args("postId", id, "publishAt", FUTURE)), "INVALID_INPUT");
        assertToolError(
                client.call(alice, "schedule_post", args("requestId", "r", "postId", "nope", "publishAt", FUTURE)),
                "INVALID_INPUT");
        assertThat(get(alice, id).field("status")).isEqualTo("DRAFT");
    }

    @Test
    void a_scheduled_post_gets_its_date_replaced_by_a_new_request() throws Exception {
        var id = createdId(alice, "req-1", "Soon");
        schedule(alice, "req-2", id, FUTURE);

        var reply = schedule(alice, "req-3", id, "2100-02-03T04:05:06Z");

        assertThat(reply.isError()).isFalse();
        assertThat(reply.field("status")).isEqualTo("SCHEDULED");
        assertThat(reply.field("publishAt")).isEqualTo("2100-02-03T04:05:06Z");
        assertThat(get(alice, id).field("publishAt")).isEqualTo("2100-02-03T04:05:06Z");
    }

    // ---- criterion 21 ---------------------------------------------------------------------------------------

    @Test
    void schedule_post_of_another_callers_post_is_post_not_found_and_the_post_is_unchanged() throws Exception {
        var alicesId = createdId(alice, "req-1", "Private words");

        var intruder = schedule(bob, "req-1", alicesId, FUTURE);
        var unknown = schedule(bob, "req-1", UUID.randomUUID().toString(), FUTURE);

        assertToolError(intruder, "POST_NOT_FOUND");
        assertThat(intruder.result()).isEqualTo(unknown.result());
        var after = get(alice, alicesId);
        assertThat(after.field("status")).isEqualTo("DRAFT");
        assertThat(after.field("publishAt")).isNull();
        assertThat(rows("post_requests", bobSubject))
                .as("nothing recorded for the intruder")
                .isZero();
    }

    @Test
    void the_owner_is_checked_before_the_input_of_schedule_post() throws Exception {
        var alicesId = createdId(alice, "req-1", "Private words");

        var intruder = schedule(bob, "req-9", alicesId, "2000-01-01T00:00:00Z");

        assertToolError(intruder, "POST_NOT_FOUND");
    }

    @Test
    void another_caller_cannot_read_a_post_through_list_posts_either() throws Exception {
        createdId(alice, "req-1", "Private words");

        var reply = client.call(bob, "list_posts", args());

        assertThat(reply.body()).doesNotContain("Private words");
    }

    // ---- criterion 22 ---------------------------------------------------------------------------------------

    @Test
    void a_repeated_schedule_changes_nothing_and_returns_the_same_post() throws Exception {
        var id = createdId(alice, "req-1", "Soon");
        var first = schedule(alice, "req-2", id, FUTURE);

        var again = schedule(alice, "req-2", id, FUTURE);

        assertThat(again.isError()).as(again.body()).isFalse();
        assertThat(again.result()).isEqualTo(first.result());
        assertThat(rows("post_requests", aliceSubject)).isEqualTo(2);
    }

    @Test
    void a_repeated_schedule_with_the_same_moment_in_another_offset_is_still_the_same_request() throws Exception {
        var id = createdId(alice, "req-1", "Soon");
        schedule(alice, "req-2", id, FUTURE);

        var again = schedule(alice, "req-2", id, FUTURE_UTC);

        assertThat(again.isError()).as(again.body()).isFalse();
        assertThat(again.field("publishAt")).isEqualTo(FUTURE_UTC);
    }

    @Test
    void schedule_with_a_reused_requestId_and_a_different_date_is_refused_and_nothing_changes() throws Exception {
        var id = createdId(alice, "req-1", "Soon");
        schedule(alice, "req-2", id, FUTURE);

        var other = schedule(alice, "req-2", id, "2100-02-03T04:05:06Z");

        assertToolError(other, "REQUEST_ID_REUSED");
        assertThat(get(alice, id).field("publishAt")).isEqualTo(FUTURE_UTC);
    }

    @Test
    void a_requestId_used_to_create_cannot_be_reused_to_schedule() throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        var reply = schedule(alice, "req-1", id, FUTURE);

        assertToolError(reply, "REQUEST_ID_REUSED");
        assertThat(get(alice, id).field("status")).isEqualTo("DRAFT");
    }

    @Test
    void two_callers_with_the_same_requestId_schedule_their_own_posts_independently() throws Exception {
        var alicesId = createdId(alice, "req-1", "Alices");
        var bobsId = createdId(bob, "req-1", "Bobs");

        var forAlice = schedule(alice, "req-2", alicesId, FUTURE);
        var forBob = schedule(bob, "req-2", bobsId, "2100-02-03T04:05:06Z");

        assertThat(forAlice.field("publishAt")).isEqualTo(FUTURE_UTC);
        assertThat(forBob.field("publishAt")).isEqualTo("2100-02-03T04:05:06Z");
        assertThat(forAlice.field("id")).isNotEqualTo(forBob.field("id"));
    }

    @Test
    void two_identical_schedules_at_the_same_moment_both_get_the_result() throws Exception {
        var id = createdId(alice, "req-1", "Soon");
        var pool = Executors.newFixedThreadPool(2);
        try {
            var one = pool.submit(() -> schedule(alice, "req-2", id, FUTURE));
            var two = pool.submit(() -> schedule(alice, "req-2", id, FUTURE));

            var first = one.get(30, TimeUnit.SECONDS);
            var second = two.get(30, TimeUnit.SECONDS);

            assertThat(first.isError()).as(first.body()).isFalse();
            assertThat(second.isError()).as(second.body()).isFalse();
            assertThat(second.result()).isEqualTo(first.result());
            assertThat(rows("post_requests", aliceSubject)).isEqualTo(2);
        } finally {
            pool.shutdownNow();
        }
    }

    // ---- criterion 23 ---------------------------------------------------------------------------------------

    @Test
    void create_post_with_a_read_only_token_is_insufficient_scope_with_the_challenge_and_stores_nothing()
            throws Exception {
        var reply = create(aliceReadOnly, "req-1", "X", "Hello");

        assertToolError(reply, "INSUFFICIENT_SCOPE");
        assertChallenge(reply);
        assertThat(rows("posts", aliceSubject)).isZero();
        assertThat(rows("post_requests", aliceSubject)).isZero();
    }

    @Test
    void schedule_post_with_a_read_only_token_is_insufficient_scope_with_the_challenge_and_changes_nothing()
            throws Exception {
        var id = createdId(alice, "req-1", "Soon");

        var reply = schedule(aliceReadOnly, "req-2", id, FUTURE);

        assertToolError(reply, "INSUFFICIENT_SCOPE");
        assertChallenge(reply);
        var after = get(alice, id);
        assertThat(after.field("status")).isEqualTo("DRAFT");
        assertThat(after.field("publishAt")).isNull();
        assertThat(rows("post_requests", aliceSubject)).isEqualTo(1);
    }

    @Test
    void the_scope_is_checked_before_the_input_is_read() throws Exception {
        var reply = client.call(aliceReadOnly, "create_post", args());

        assertToolError(reply, "INSUFFICIENT_SCOPE");
    }

    @Test
    void a_read_only_token_can_still_use_the_read_tools() throws Exception {
        var id = createdId(alice, "req-1", "Readable");

        assertThat(get(aliceReadOnly, id).isError()).isFalse();
        assertThat(client.call(aliceReadOnly, "list_posts", args()).isError()).isFalse();
    }

    private void assertChallenge(Reply reply) {
        var challenge = reply.json().read("$.result._meta['mcp/www_authenticate']");
        assertThat(challenge).isInstanceOf(List.class);
        var values = new ArrayList<String>();
        ((List<?>) challenge).forEach(v -> values.add(String.valueOf(v)));
        assertThat(values).hasSize(1);
        assertThat(values.get(0))
                .startsWith("Bearer")
                .contains("resource_metadata=\"http://localhost/.well-known/oauth-protected-resource/mcp\"")
                .contains("error=\"insufficient_scope\"")
                .contains("error_description=\"");
    }
}
