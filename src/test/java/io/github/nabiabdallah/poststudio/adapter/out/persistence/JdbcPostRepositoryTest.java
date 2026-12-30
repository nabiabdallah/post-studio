package io.github.nabiabdallah.poststudio.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import io.github.nabiabdallah.poststudio.support.PostgresTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;

/** The Postgres adapter against a real database and the real migrations (rolled back per test). */
@PostgresTest
class JdbcPostRepositoryTest {

    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00.123456Z");

    @Autowired
    JdbcClient jdbc;

    JdbcPostRepository repository;

    @BeforeEach
    void setUp() {
        repository = new JdbcPostRepository(jdbc);
    }

    private Post draft(String owner, int seconds) {
        return Post.draft(UUID.randomUUID(), owner, Channel.INSTAGRAM, "Text " + seconds, T0.plusSeconds(seconds));
    }

    private Post inserted(String owner, int seconds) {
        var post = draft(owner, seconds);
        repository.insert(post);
        return post;
    }

    @Test
    void a_post_round_trips_with_every_field() {
        var post = draft("alice", 0);

        repository.insert(post);

        assertThat(repository.findByIdAndOwner(post.id(), "alice")).contains(post);
    }

    @Test
    void timestamps_come_back_exactly_at_microsecond_precision() {
        var post = draft("alice", 0);
        repository.insert(post);

        var read = repository.findByIdAndOwner(post.id(), "alice").orElseThrow();

        assertThat(read.createdAt()).isEqualTo(Instant.parse("2030-01-01T10:00:00.123456Z"));
    }

    @Test
    void text_with_unicode_and_newlines_round_trips_unchanged() {
        var text = "Line one\nLine two 😀 éè \"quoted\" 'single' ; drop table posts; --";
        var post = Post.draft(UUID.randomUUID(), "alice", Channel.LINKEDIN, text, T0);

        repository.insert(post);

        assertThat(repository.findByIdAndOwner(post.id(), "alice").orElseThrow().text())
                .isEqualTo(text);
    }

    @Test
    void a_text_of_the_longest_limit_is_stored() {
        var post = Post.draft(UUID.randomUUID(), "alice", Channel.LINKEDIN, "a".repeat(3000), T0);

        repository.insert(post);

        assertThat(repository.findByIdAndOwner(post.id(), "alice").orElseThrow().text())
                .hasSize(3000);
    }

    @Test
    void reading_by_id_is_scoped_to_the_owner() {
        var post = inserted("alice", 0);

        assertThat(repository.findByIdAndOwner(post.id(), "bob")).isEmpty();
        assertThat(repository.findByIdAndOwner(UUID.randomUUID(), "alice")).isEmpty();
    }

    @Test
    void the_locking_read_is_scoped_to_the_owner_too() {
        var post = inserted("alice", 0);

        assertThat(repository.findByIdAndOwnerForUpdate(post.id(), "alice")).contains(post);
        assertThat(repository.findByIdAndOwnerForUpdate(post.id(), "bob")).isEmpty();
    }

    @Test
    void an_owner_that_only_looks_like_another_is_still_another_owner() {
        var post = inserted("alice", 0);

        assertThat(repository.findByIdAndOwner(post.id(), "Alice")).isEmpty();
        assertThat(repository.findByIdAndOwner(post.id(), "alice ")).isEmpty();
        assertThat(repository.findByIdAndOwner(post.id(), "alice%")).isEmpty();
    }

    @Test
    void a_list_has_only_the_owners_posts_newest_first() {
        var oldest = inserted("alice", 1);
        inserted("bob", 2);
        var newest = inserted("alice", 3);
        var middle = inserted("alice", 2);

        assertThat(repository.findByOwner("alice", null, 50)).containsExactly(newest, middle, oldest);
    }

    @Test
    void posts_created_at_the_same_moment_have_a_stable_order() {
        for (int i = 0; i < 5; i++) {
            inserted("alice", 0);
        }

        var first = repository.findByOwner("alice", null, 50);
        var second = repository.findByOwner("alice", null, 50);

        assertThat(first).hasSize(5).isEqualTo(second);
    }

    @Test
    void a_list_respects_the_limit_and_keeps_the_newest() {
        inserted("alice", 1);
        var second = inserted("alice", 2);
        var third = inserted("alice", 3);

        assertThat(repository.findByOwner("alice", null, 2)).containsExactly(third, second);
    }

    @Test
    void a_list_respects_the_status_filter() {
        var draft = inserted("alice", 1);
        var toSchedule = inserted("alice", 2);
        repository.updateSchedule(toSchedule.id(), T0.plusSeconds(86_400));

        assertThat(repository.findByOwner("alice", PostStatus.DRAFT, 50)).containsExactly(draft);
        assertThat(repository.findByOwner("alice", PostStatus.SCHEDULED, 50))
                .extracting(Post::id)
                .containsExactly(toSchedule.id());
    }

    @Test
    void scheduling_stores_the_status_and_the_date() {
        var post = inserted("alice", 0);
        var when = Instant.parse("2031-05-06T07:08:09.654321Z");

        repository.updateSchedule(post.id(), when);

        var read = repository.findByIdAndOwner(post.id(), "alice").orElseThrow();
        assertThat(read.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(read.publishAt()).isEqualTo(when);
        assertThat(read.text()).isEqualTo(post.text());
        assertThat(read.createdAt()).isEqualTo(post.createdAt());
    }

    @Test
    void scheduling_again_replaces_the_date() {
        var post = inserted("alice", 0);
        repository.updateSchedule(post.id(), T0.plusSeconds(100));

        repository.updateSchedule(post.id(), T0.plusSeconds(200));

        assertThat(repository.findByIdAndOwner(post.id(), "alice").orElseThrow().publishAt())
                .isEqualTo(T0.plusSeconds(200));
    }

    @Test
    void the_same_post_id_cannot_be_inserted_twice() {
        var post = inserted("alice", 0);

        assertThatThrownBy(() -> repository.insert(post)).isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void the_database_refuses_a_scheduled_post_without_a_date() {
        assertThatThrownBy(
                        () -> jdbc.sql("insert into posts (id, owner, channel, text, status, publish_at, created_at) "
                                        + "values (:id, 'alice', 'X', 'hi', 'SCHEDULED', null, now())")
                                .param("id", UUID.randomUUID())
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void the_database_refuses_a_draft_with_a_date() {
        assertThatThrownBy(
                        () -> jdbc.sql("insert into posts (id, owner, channel, text, status, publish_at, created_at) "
                                        + "values (:id, 'alice', 'X', 'hi', 'DRAFT', now(), now())")
                                .param("id", UUID.randomUUID())
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void the_database_refuses_an_unknown_channel() {
        assertThatThrownBy(
                        () -> jdbc.sql("insert into posts (id, owner, channel, text, status, publish_at, created_at) "
                                        + "values (:id, 'alice', 'FACEBOOK', 'hi', 'DRAFT', null, now())")
                                .param("id", UUID.randomUUID())
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void the_database_refuses_an_unknown_status() {
        assertThatThrownBy(
                        () -> jdbc.sql("insert into posts (id, owner, channel, text, status, publish_at, created_at) "
                                        + "values (:id, 'alice', 'X', 'hi', 'PUBLISHED', null, now())")
                                .param("id", UUID.randomUUID())
                                .update())
                .isInstanceOf(DataIntegrityViolationException.class);
    }

    @Test
    void a_new_request_is_recorded_and_found_for_its_owner_only() {
        var record = new RequestRecord("alice", "req-1", "create_post", "a".repeat(64), UUID.randomUUID());

        assertThat(repository.recordRequest(record)).isEmpty();

        assertThat(repository.findRequest("alice", "req-1")).contains(record);
        assertThat(repository.findRequest("bob", "req-1")).isEmpty();
        assertThat(repository.findRequest("alice", "req-2")).isEmpty();
    }

    @Test
    void recording_an_existing_request_returns_the_first_row_and_keeps_it() {
        var first = new RequestRecord("alice", "req-1", "create_post", "a".repeat(64), UUID.randomUUID());
        var second = new RequestRecord("alice", "req-1", "create_post", "b".repeat(64), UUID.randomUUID());
        repository.recordRequest(first);

        var result = repository.recordRequest(second);

        assertThat(result).contains(first);
        assertThat(repository.findRequest("alice", "req-1")).contains(first);
    }

    @Test
    void the_same_request_id_from_another_owner_is_a_separate_request() {
        var alices = new RequestRecord("alice", "req-1", "create_post", "a".repeat(64), UUID.randomUUID());
        var bobs = new RequestRecord("bob", "req-1", "create_post", "a".repeat(64), UUID.randomUUID());
        repository.recordRequest(alices);

        assertThat(repository.recordRequest(bobs)).isEmpty();

        assertThat(repository.findRequest("alice", "req-1")).contains(alices);
        assertThat(repository.findRequest("bob", "req-1")).contains(bobs);
    }

    @Test
    void request_ids_of_100_characters_are_stored() {
        var record = new RequestRecord("alice", "r".repeat(100), "schedule_post", "c".repeat(64), UUID.randomUUID());

        assertThat(repository.recordRequest(record)).isEmpty();

        assertThat(repository.findRequest("alice", "r".repeat(100))).contains(record);
    }

    @Test
    void a_subject_of_255_characters_is_stored() {
        var owner = "s".repeat(255);
        var post = Post.draft(UUID.randomUUID(), owner, Channel.X, "hi", T0);

        repository.insert(post);

        assertThat(repository.findByIdAndOwner(post.id(), owner)).contains(post);
    }
}
