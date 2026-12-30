package io.github.nabiabdallah.poststudio.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.nabiabdallah.poststudio.application.port.in.GetPostCommand;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostNotFoundException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** get_post (criteria 14, 15). */
class GetPostServiceTest {

    private final InMemoryPostRepository repository = new InMemoryPostRepository();
    private final GetPostService service = new GetPostService(repository);

    private Post stored(String owner) {
        var post = Post.draft(UUID.randomUUID(), owner, Channel.X, "Hello", Instant.parse("2030-01-01T10:00:00Z"));
        repository.insert(post);
        return post;
    }

    @Test
    void the_callers_own_post_is_returned() {
        var post = stored("alice");

        assertThat(service.get(new GetPostCommand("alice", post.id()))).isEqualTo(post);
    }

    @Test
    void an_unknown_id_is_post_not_found() {
        assertThatThrownBy(() -> service.get(new GetPostCommand("alice", UUID.randomUUID())))
                .isInstanceOf(PostNotFoundException.class);
    }

    @Test
    void another_callers_post_is_post_not_found() {
        var post = stored("alice");

        assertThatThrownBy(() -> service.get(new GetPostCommand("bob", post.id())))
                .isInstanceOf(PostNotFoundException.class);
    }

    @Test
    void an_unknown_id_and_another_callers_post_give_the_same_message() {
        var post = stored("alice");

        var other = catchMessage(new GetPostCommand("bob", post.id()));
        var unknown = catchMessage(new GetPostCommand("bob", UUID.randomUUID()));

        assertThat(other).isNotBlank().isEqualTo(unknown);
    }

    @Test
    void the_message_does_not_contain_the_id_or_the_subject() {
        var id = UUID.randomUUID();

        assertThat(catchMessage(new GetPostCommand("subject-secret", id)))
                .doesNotContain(id.toString())
                .doesNotContain("subject-secret");
    }

    private String catchMessage(GetPostCommand command) {
        try {
            service.get(command);
        } catch (PostNotFoundException e) {
            return e.getMessage();
        }
        throw new AssertionError("expected PostNotFoundException");
    }
}
