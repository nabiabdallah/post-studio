package io.github.nabiabdallah.poststudio.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nabiabdallah.poststudio.application.port.in.CreatePostCommand;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import io.github.nabiabdallah.poststudio.domain.RequestIdReusedException;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** create_post (criteria 7 to 13). No Spring, in-memory repository. */
class CreatePostServiceTest {

    private static final Instant NOW = Instant.parse("2030-01-01T10:00:00.123456Z");

    private final InMemoryPostRepository repository = new InMemoryPostRepository();
    private final CreatePostService service =
            new CreatePostService(repository, Clock.fixed(NOW, java.time.ZoneOffset.UTC));

    private static CreatePostCommand command(String owner, String requestId, String channel, String text) {
        return new CreatePostCommand(owner, requestId, channel, text);
    }

    @Test
    void a_valid_input_stores_and_returns_a_draft_owned_by_the_caller() {
        var post = service.create(command("alice", "req-1", "LINKEDIN", "Hello world"));

        assertThat(post.id()).isNotNull();
        assertThat(post.owner()).isEqualTo("alice");
        assertThat(post.channel()).isEqualTo(Channel.LINKEDIN);
        assertThat(post.text()).isEqualTo("Hello world");
        assertThat(post.status()).isEqualTo(PostStatus.DRAFT);
        assertThat(post.publishAt()).isNull();
        assertThat(post.createdAt()).isEqualTo(NOW);
        assertThat(repository.all()).containsExactly(post);
    }

    @Test
    void the_creation_time_is_cut_to_microseconds_so_the_stored_value_equals_the_returned_one() {
        var withNanos = Instant.parse("2030-01-01T10:00:00.123456789Z");
        var precise = new CreatePostService(repository, Clock.fixed(withNanos, java.time.ZoneOffset.UTC));

        var post = precise.create(command("alice", "req-1", "X", "Hello"));

        assertThat(post.createdAt()).isEqualTo(Instant.parse("2030-01-01T10:00:00.123456Z"));
    }

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void text_exactly_at_the_channel_limit_is_stored(String channel, int max) {
        var post = service.create(command("alice", "req-1", channel, "a".repeat(max)));

        assertThat(repository.all()).containsExactly(post);
    }

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void one_character_more_than_the_limit_is_rejected_and_nothing_is_stored(String channel, int max) {
        assertThatThrownBy(() -> service.create(command("alice", "req-1", channel, "a".repeat(max + 1))))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.all()).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  ", "\n"})
    void blank_text_is_rejected_and_nothing_is_stored(String text) {
        assertThatThrownBy(() -> service.create(command("alice", "req-1", "X", text)))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.all()).isEmpty();
        assertThat(repository.requests).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"FACEBOOK", "linkedin", " "})
    void an_unknown_or_missing_channel_is_rejected_and_nothing_is_stored(String channel) {
        assertThatThrownBy(() -> service.create(command("alice", "req-1", channel, "Hello")))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.all()).isEmpty();
        assertThat(repository.requests).isEmpty();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   "})
    void a_missing_or_blank_request_id_is_rejected_and_nothing_is_stored(String requestId) {
        assertThatThrownBy(() -> service.create(command("alice", requestId, "X", "Hello")))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.all()).isEmpty();
        assertThat(repository.requests).isEmpty();
    }

    @Test
    void a_request_id_of_100_characters_is_accepted_and_101_is_rejected() {
        service.create(command("alice", "r".repeat(100), "X", "Hello"));

        assertThatThrownBy(() -> service.create(command("alice", "r".repeat(101), "X", "Hello")))
                .isInstanceOf(InvalidInputException.class);
        assertThat(repository.all()).hasSize(1);
    }

    @Test
    void the_same_caller_request_id_and_input_again_returns_the_original_post_and_stores_only_one() {
        var first = service.create(command("alice", "req-1", "X", "Hello"));

        var again = service.create(command("alice", "req-1", "X", "Hello"));

        assertThat(again).isEqualTo(first);
        assertThat(repository.all()).containsExactly(first);
    }

    @Test
    void a_repeat_returns_the_original_even_when_the_clock_has_moved() {
        var clock = new MutableClock(NOW);
        var moving = new CreatePostService(repository, clock);
        var first = moving.create(command("alice", "req-1", "X", "Hello"));
        clock.advance(java.time.Duration.ofHours(1));

        var again = moving.create(command("alice", "req-1", "X", "Hello"));

        assertThat(again).isEqualTo(first);
        assertThat(repository.all()).hasSize(1);
    }

    @Test
    void the_same_request_id_with_different_text_is_refused_and_nothing_changes() {
        var first = service.create(command("alice", "req-1", "X", "Hello"));

        assertThatThrownBy(() -> service.create(command("alice", "req-1", "X", "Hello again")))
                .isInstanceOf(RequestIdReusedException.class);

        assertThat(repository.all()).containsExactly(first);
    }

    @Test
    void the_same_request_id_with_a_different_channel_is_refused() {
        service.create(command("alice", "req-1", "X", "Hello"));

        assertThatThrownBy(() -> service.create(command("alice", "req-1", "LINKEDIN", "Hello")))
                .isInstanceOf(RequestIdReusedException.class);

        assertThat(repository.all()).hasSize(1);
    }

    @Test
    void inputs_that_only_look_alike_are_different_requests() {
        // Length-prefixed fingerprint fields: moving a character between fields must not collide.
        service.create(command("alice", "req-1", "X", "ab"));

        assertThatThrownBy(() -> service.create(command("alice", "req-1", "X", "ab ")))
                .isInstanceOf(RequestIdReusedException.class);
    }

    @Test
    void the_error_for_a_reused_request_id_does_not_contain_the_request_id_or_text() {
        service.create(command("alice", "req-SECRET", "X", "Hello"));

        assertThatThrownBy(() -> service.create(command("alice", "req-SECRET", "X", "TEXT-SECRET")))
                .isInstanceOf(RequestIdReusedException.class)
                .message()
                .doesNotContain("req-SECRET")
                .doesNotContain("TEXT-SECRET")
                .doesNotContain("alice");
    }

    @Test
    void another_caller_using_the_same_request_id_gets_a_separate_post() {
        var alices = service.create(command("alice", "req-1", "X", "Hello"));

        var bobs = service.create(command("bob", "req-1", "X", "Hello"));

        assertThat(bobs.id()).isNotEqualTo(alices.id());
        assertThat(bobs.owner()).isEqualTo("bob");
        assertThat(repository.all()).containsExactlyInAnyOrder(alices, bobs);
    }

    @Test
    void another_caller_using_the_same_request_id_with_different_input_is_not_refused() {
        service.create(command("alice", "req-1", "X", "Hello"));

        var bobs = service.create(command("bob", "req-1", "LINKEDIN", "Something else"));

        assertThat(bobs.owner()).isEqualTo("bob");
        assertThat(repository.all()).hasSize(2);
    }

    @Test
    void a_request_id_used_for_scheduling_cannot_be_reused_to_create() {
        var post = service.create(command("alice", "req-1", "X", "Hello"));
        repository.requests.clear();
        repository.recordRequest(new RequestRecord("alice", "req-2", "schedule_post", "0".repeat(64), post.id()));

        assertThatThrownBy(() -> service.create(command("alice", "req-2", "X", "Hello")))
                .isInstanceOf(RequestIdReusedException.class);
        assertThat(repository.all()).hasSize(1);
    }

    @Test
    void the_loser_of_a_race_gets_the_winners_post_and_stores_nothing_more() {
        // Two identical calls at the same moment: both see no request, but only one claim wins. The loser's
        // claim returns the winner's row and the loser answers with the winner's post.
        var winner = service.create(command("alice", "req-1", "X", "Hello"));
        var raced = new InMemoryPostRepository() {
            @Override
            public Optional<RequestRecord> findRequest(String owner, String requestId) {
                return Optional.empty(); // the loser looked before the winner recorded
            }
        };
        raced.insert(winner);
        raced.requests.putAll(repository.requests);
        var loser = new CreatePostService(raced, Clock.fixed(NOW, java.time.ZoneOffset.UTC));

        var result = loser.create(command("alice", "req-1", "X", "Hello"));

        assertThat(result).isEqualTo(winner);
        assertThat(raced.all()).containsExactly(winner);
    }

    @Test
    void the_loser_of_a_race_with_different_input_is_refused() {
        var winner = service.create(command("alice", "req-1", "X", "Hello"));
        var raced = new InMemoryPostRepository() {
            @Override
            public Optional<RequestRecord> findRequest(String owner, String requestId) {
                return Optional.empty();
            }
        };
        raced.insert(winner);
        raced.requests.putAll(repository.requests);
        var loser = new CreatePostService(raced, Clock.fixed(NOW, java.time.ZoneOffset.UTC));

        assertThatThrownBy(() -> loser.create(command("alice", "req-1", "X", "Different")))
                .isInstanceOf(RequestIdReusedException.class);
        assertThat(raced.all()).containsExactly(winner);
    }

    @Test
    void every_created_post_gets_its_own_id() {
        var one = service.create(command("alice", "req-1", "X", "Hello"));
        var two = service.create(command("alice", "req-2", "X", "Hello"));

        assertThat(one.id()).isNotEqualTo(two.id());
        assertThat(repository.all()).hasSize(2).extracting(Post::owner).containsOnly("alice");
    }
}
