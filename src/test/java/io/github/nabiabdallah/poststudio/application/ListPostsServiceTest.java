package io.github.nabiabdallah.poststudio.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nabiabdallah.poststudio.application.port.in.ListPostsCommand;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** list_posts (criteria 16, 17). */
class ListPostsServiceTest {

    private static final Instant T0 = Instant.parse("2030-01-01T10:00:00Z");

    private final InMemoryPostRepository repository = new InMemoryPostRepository();
    private final ListPostsService service = new ListPostsService(repository);

    private Post stored(String owner, int minutes) {
        var post = Post.draft(UUID.randomUUID(), owner, Channel.X, "Post " + minutes, T0.plusSeconds(minutes * 60L));
        repository.insert(post);
        return post;
    }

    private Post scheduled(String owner, int minutes) {
        var draft = stored(owner, minutes);
        repository.updateSchedule(draft.id(), T0.plusSeconds(86_400));
        return repository.posts.get(draft.id());
    }

    @Test
    void only_the_callers_posts_are_returned_newest_first() {
        var oldest = stored("alice", 1);
        stored("bob", 2);
        var newest = stored("alice", 3);
        stored("bob", 4);
        var middle = stored("alice", 2);

        var list = service.list(new ListPostsCommand("alice", null, null));

        assertThat(list).containsExactly(newest, middle, oldest);
    }

    @Test
    void a_caller_without_posts_gets_an_empty_list_not_an_error() {
        stored("alice", 1);

        assertThat(service.list(new ListPostsCommand("bob", null, null))).isEmpty();
    }

    @Test
    void the_status_filter_is_respected() {
        var draft = stored("alice", 1);
        var scheduled = scheduled("alice", 2);

        assertThat(service.list(new ListPostsCommand("alice", "DRAFT", null))).containsExactly(draft);
        assertThat(service.list(new ListPostsCommand("alice", "SCHEDULED", null)))
                .containsExactly(scheduled);
        assertThat(service.list(new ListPostsCommand("alice", null, null))).hasSize(2);
    }

    @Test
    void the_status_filter_never_returns_another_callers_posts() {
        scheduled("bob", 1);

        assertThat(service.list(new ListPostsCommand("alice", "SCHEDULED", null)))
                .isEmpty();
    }

    @Test
    void the_limit_is_respected_and_keeps_the_newest() {
        stored("alice", 1);
        var second = stored("alice", 2);
        var third = stored("alice", 3);

        assertThat(service.list(new ListPostsCommand("alice", null, 2))).containsExactly(third, second);
        assertThat(service.list(new ListPostsCommand("alice", null, 1))).containsExactly(third);
    }

    @Test
    void without_a_limit_twenty_posts_are_returned() {
        for (int i = 0; i < 25; i++) {
            stored("alice", i);
        }

        assertThat(service.list(new ListPostsCommand("alice", null, null))).hasSize(20);
    }

    @Test
    void a_limit_of_50_is_accepted() {
        for (int i = 0; i < 55; i++) {
            stored("alice", i);
        }

        assertThat(service.list(new ListPostsCommand("alice", null, 50))).hasSize(50);
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 51, 1000, Integer.MIN_VALUE, Integer.MAX_VALUE})
    void a_limit_outside_1_to_50_is_invalid_input(int limit) {
        assertThatThrownBy(() -> service.list(new ListPostsCommand("alice", null, limit)))
                .isInstanceOf(InvalidInputException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"PUBLISHED", "draft", "", " "})
    void an_unknown_status_is_invalid_input(String status) {
        assertThatThrownBy(() -> service.list(new ListPostsCommand("alice", status, null)))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void the_status_names_are_the_domain_ones() {
        assertThat(PostStatus.values()).containsExactly(PostStatus.DRAFT, PostStatus.SCHEDULED);
    }
}
