package io.github.nabiabdallah.poststudio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Input the database cannot store is invalid input, not an internal error. */
class PostHardeningTest {

    private static final Instant NOW = Instant.parse("2030-01-01T00:00:00Z");

    @Test
    void text_with_a_nul_character_is_invalid() {
        assertThatThrownBy(() -> Post.draft(UUID.randomUUID(), "o", Channel.X, "a\u0000b", NOW))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void request_id_with_a_nul_character_is_invalid() {
        assertThatThrownBy(() -> new RequestId("a\u0000b")).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void a_publication_date_beyond_year_9999_is_invalid() {
        var post = Post.draft(UUID.randomUUID(), "o", Channel.X, "hello", NOW);
        assertThatThrownBy(() -> post.scheduled(Instant.parse("+300000-01-01T00:00:00Z"), NOW))
                .isInstanceOf(InvalidInputException.class);
        assertThat(post.scheduled(Instant.parse("9999-01-01T00:00:00Z"), NOW).publishAt())
                .isEqualTo(Instant.parse("9999-01-01T00:00:00Z"));
    }
}
