package io.github.nabiabdallah.poststudio.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostCommand;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostNotFoundException;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import io.github.nabiabdallah.poststudio.domain.RequestIdReusedException;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** schedule_post (criteria 18 to 22). No Spring, in-memory repository. */
class SchedulePostServiceTest {

    private static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");
    private static final Instant LATER = NOW.plus(Duration.ofDays(1));

    private final InMemoryPostRepository repository = new InMemoryPostRepository();
    private final MutableClock clock = new MutableClock(NOW);
    private final SchedulePostService service = new SchedulePostService(repository, clock);

    private Post draftOf(String owner) {
        var post = Post.draft(UUID.randomUUID(), owner, Channel.LINKEDIN, "Hello", NOW.minusSeconds(60));
        repository.insert(post);
        return post;
    }

    private static SchedulePostCommand command(String owner, String requestId, UUID postId, Instant publishAt) {
        return new SchedulePostCommand(owner, requestId, postId, publishAt);
    }

    @Test
    void a_draft_with_a_future_date_becomes_scheduled_and_is_stored() {
        var draft = draftOf("alice");

        var result = service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThat(result.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(result.publishAt()).isEqualTo(LATER);
        assertThat(result.id()).isEqualTo(draft.id());
        assertThat(result.text()).isEqualTo(draft.text());
        assertThat(result.channel()).isEqualTo(draft.channel());
        assertThat(result.createdAt()).isEqualTo(draft.createdAt());
        assertThat(repository.posts.get(draft.id())).isEqualTo(result);
    }

    @Test
    void a_date_equal_to_now_is_invalid_input_and_the_post_is_unchanged() {
        var draft = draftOf("alice");

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), NOW)))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(draft);
        assertThat(repository.scheduleUpdates).isZero();
    }

    @Test
    void a_date_in_the_past_is_invalid_input_and_the_post_is_unchanged() {
        var draft = draftOf("alice");

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), NOW.minusSeconds(1))))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(draft);
    }

    @Test
    void a_missing_date_is_invalid_input_and_the_post_is_unchanged() {
        var draft = draftOf("alice");

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), null)))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(draft);
    }

    @Test
    void a_failed_attempt_does_not_use_up_the_request_id() {
        var draft = draftOf("alice");
        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), NOW.minusSeconds(1))))
                .isInstanceOf(InvalidInputException.class);

        var retried = service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThat(retried.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(retried.publishAt()).isEqualTo(LATER);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"  "})
    void a_missing_or_blank_request_id_is_invalid_input_and_the_post_is_unchanged(String requestId) {
        var draft = draftOf("alice");

        assertThatThrownBy(() -> service.schedule(command("alice", requestId, draft.id(), LATER)))
                .isInstanceOf(InvalidInputException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(draft);
    }

    @Test
    void a_request_id_over_100_characters_is_invalid_input() {
        var draft = draftOf("alice");

        assertThatThrownBy(() -> service.schedule(command("alice", "r".repeat(101), draft.id(), LATER)))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void a_scheduled_post_gets_its_date_replaced_by_a_new_request() {
        var draft = draftOf("alice");
        service.schedule(command("alice", "req-1", draft.id(), LATER));
        var newer = LATER.plus(Duration.ofDays(2));

        var result = service.schedule(command("alice", "req-2", draft.id(), newer));

        assertThat(result.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(result.publishAt()).isEqualTo(newer);
        assertThat(repository.posts.get(draft.id()).publishAt()).isEqualTo(newer);
    }

    @Test
    void another_callers_post_is_post_not_found_and_unchanged() {
        var draft = draftOf("alice");

        assertThatThrownBy(() -> service.schedule(command("bob", "req-1", draft.id(), LATER)))
                .isInstanceOf(PostNotFoundException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(draft);
        assertThat(repository.requests)
                .as("the request id of the intruder is not recorded")
                .isEmpty();
    }

    @Test
    void an_unknown_post_is_post_not_found() {
        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", UUID.randomUUID(), LATER)))
                .isInstanceOf(PostNotFoundException.class);
    }

    @Test
    void another_callers_post_answers_the_same_as_an_unknown_one() {
        var draft = draftOf("alice");

        var other = messageOf(command("bob", "req-1", draft.id(), LATER));
        var unknown = messageOf(command("bob", "req-1", UUID.randomUUID(), LATER));

        assertThat(other).isNotBlank().isEqualTo(unknown);
    }

    @Test
    void the_owner_is_checked_before_every_other_rule() {
        var draft = draftOf("alice");

        // Blank request id and a date in the past: the stranger still only learns "not found".
        assertThatThrownBy(() -> service.schedule(command("bob", " ", draft.id(), NOW.minusSeconds(10))))
                .isInstanceOf(PostNotFoundException.class);
        assertThatThrownBy(() -> service.schedule(command("bob", null, draft.id(), null)))
                .isInstanceOf(PostNotFoundException.class);
    }

    @Test
    void the_owner_is_checked_before_the_request_id_is_looked_up() {
        // Bob reusing a request id that Alice used for her own post must not reveal anything either.
        var alices = draftOf("alice");
        service.schedule(command("alice", "req-1", alices.id(), LATER));

        assertThatThrownBy(() -> service.schedule(command("bob", "req-1", alices.id(), LATER.plusSeconds(5))))
                .isInstanceOf(PostNotFoundException.class);
    }

    @Test
    void the_same_caller_request_id_and_input_again_changes_nothing_and_returns_the_post() {
        var draft = draftOf("alice");
        var first = service.schedule(command("alice", "req-1", draft.id(), LATER));

        var again = service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThat(again).isEqualTo(first);
        assertThat(repository.scheduleUpdates).isEqualTo(1);
        assertThat(repository.requests).hasSize(1);
    }

    @Test
    void a_repeat_after_the_date_has_passed_still_returns_the_original() {
        var draft = draftOf("alice");
        var first = service.schedule(command("alice", "req-1", draft.id(), LATER));
        clock.advance(Duration.ofDays(2));

        var again = service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThat(again).isEqualTo(first);
        assertThat(repository.scheduleUpdates).isEqualTo(1);
    }

    @Test
    void a_repeat_after_a_later_reschedule_shows_the_current_state() {
        var draft = draftOf("alice");
        service.schedule(command("alice", "req-1", draft.id(), LATER));
        var newer = LATER.plus(Duration.ofDays(5));
        service.schedule(command("alice", "req-2", draft.id(), newer));

        var replay = service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThat(replay.publishAt()).isEqualTo(newer);
        assertThat(repository.scheduleUpdates).isEqualTo(2);
    }

    @Test
    void the_same_request_id_with_a_different_date_is_refused_and_nothing_changes() {
        var draft = draftOf("alice");
        var first = service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), LATER.plusSeconds(1))))
                .isInstanceOf(RequestIdReusedException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(first);
    }

    @Test
    void a_reused_request_id_is_refused_even_when_the_new_date_is_in_the_past() {
        var draft = draftOf("alice");
        service.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), NOW.minusSeconds(1))))
                .isInstanceOf(RequestIdReusedException.class);
    }

    @Test
    void the_same_request_id_for_another_post_is_refused() {
        var one = draftOf("alice");
        var two = draftOf("alice");
        service.schedule(command("alice", "req-1", one.id(), LATER));

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", two.id(), LATER)))
                .isInstanceOf(RequestIdReusedException.class);

        assertThat(repository.posts.get(two.id())).isEqualTo(two);
    }

    @Test
    void a_request_id_used_to_create_a_post_cannot_be_reused_to_schedule() {
        var draft = draftOf("alice");
        repository.recordRequest(new RequestRecord("alice", "req-1", "create_post", "0".repeat(64), draft.id()));

        assertThatThrownBy(() -> service.schedule(command("alice", "req-1", draft.id(), LATER)))
                .isInstanceOf(RequestIdReusedException.class);

        assertThat(repository.posts.get(draft.id())).isEqualTo(draft);
    }

    @Test
    void two_callers_with_the_same_request_id_schedule_their_own_posts_independently() {
        var alices = draftOf("alice");
        var bobs = draftOf("bob");

        var forAlice = service.schedule(command("alice", "req-1", alices.id(), LATER));
        var forBob = service.schedule(command("bob", "req-1", bobs.id(), LATER.plusSeconds(60)));

        assertThat(forAlice.publishAt()).isEqualTo(LATER);
        assertThat(forBob.publishAt()).isEqualTo(LATER.plusSeconds(60));
        assertThat(forAlice.id()).isNotEqualTo(forBob.id());
    }

    @Test
    void the_loser_of_a_race_gets_the_current_post_and_does_not_update_again() {
        var draft = draftOf("alice");
        var first = service.schedule(command("alice", "req-1", draft.id(), LATER));
        var racing = new SchedulePostService(new RaceOn(repository), clock);

        var result = racing.schedule(command("alice", "req-1", draft.id(), LATER));

        assertThat(result).isEqualTo(first);
        assertThat(repository.scheduleUpdates).isEqualTo(1);
    }

    @Test
    void the_loser_of_a_race_with_a_different_date_is_refused() {
        var draft = draftOf("alice");
        service.schedule(command("alice", "req-1", draft.id(), LATER));
        var racing = new SchedulePostService(new RaceOn(repository), clock);

        assertThatThrownBy(() -> racing.schedule(command("alice", "req-1", draft.id(), LATER.plusSeconds(9))))
                .isInstanceOf(RequestIdReusedException.class);
        assertThat(repository.scheduleUpdates).isEqualTo(1);
    }

    /** The caller looked up the request key before the winner recorded it, so its own claim loses. */
    private static final class RaceOn extends InMemoryPostRepository {
        private final InMemoryPostRepository shared;

        RaceOn(InMemoryPostRepository shared) {
            this.shared = shared;
            this.posts.putAll(shared.posts);
            this.requests.putAll(shared.requests);
        }

        @Override
        public Optional<RequestRecord> findRequest(String owner, String requestId) {
            return Optional.empty();
        }

        @Override
        public void updateSchedule(UUID id, Instant publishAt) {
            shared.updateSchedule(id, publishAt);
            super.updateSchedule(id, publishAt);
        }
    }

    private String messageOf(SchedulePostCommand command) {
        try {
            service.schedule(command);
        } catch (PostNotFoundException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected PostNotFoundException");
    }
}
