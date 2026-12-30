package io.github.nabiabdallah.poststudio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** The post rules: text limit per channel (8), blank text (9), future-only schedule (18, 19). */
class PostTest {

    private static final Instant NOW = Instant.parse("2030-01-01T10:00:00Z");
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    private static Post draft(Channel channel, String text) {
        return Post.draft(ID, "alice", channel, text, NOW);
    }

    @Test
    void a_new_post_is_a_draft_owned_by_its_creator_without_a_publishing_date() {
        var post = draft(Channel.LINKEDIN, "Hello");

        assertThat(post.id()).isEqualTo(ID);
        assertThat(post.owner()).isEqualTo("alice");
        assertThat(post.channel()).isEqualTo(Channel.LINKEDIN);
        assertThat(post.text()).isEqualTo("Hello");
        assertThat(post.status()).isEqualTo(PostStatus.DRAFT);
        assertThat(post.publishAt()).isNull();
        assertThat(post.createdAt()).isEqualTo(NOW);
    }

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void text_exactly_at_the_channel_limit_is_accepted(Channel channel, int max) {
        assertThat(draft(channel, "a".repeat(max)).text()).hasSize(max);
    }

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void one_character_over_the_channel_limit_is_invalid_input(Channel channel, int max) {
        assertThatThrownBy(() -> draft(channel, "a".repeat(max + 1))).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void the_limit_counts_characters_not_utf16_units() {
        // U+1F600 is one character but two UTF-16 units: 280 of them fit on X, 281 do not.
        var emoji = new String(Character.toChars(0x1F600));
        assertThat(draft(Channel.X, emoji.repeat(280)).text()).isNotNull();
        assertThatThrownBy(() -> draft(Channel.X, emoji.repeat(281))).isInstanceOf(InvalidInputException.class);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "   ", "\n", "\t \n"})
    void blank_text_is_invalid_input(String text) {
        assertThatThrownBy(() -> draft(Channel.X, text)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void the_error_message_does_not_contain_the_text() {
        assertThatThrownBy(() -> draft(Channel.X, "SECRET-POST-TEXT".repeat(100)))
                .isInstanceOf(InvalidInputException.class)
                .message()
                .doesNotContain("SECRET-POST-TEXT");
    }

    @Test
    void scheduling_a_draft_in_the_future_gives_a_scheduled_copy() {
        var draft = draft(Channel.X, "Hello");
        var when = NOW.plusSeconds(1);

        var scheduled = draft.scheduled(when, NOW);

        assertThat(scheduled.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(scheduled.publishAt()).isEqualTo(when);
        assertThat(scheduled)
                .usingRecursiveComparison()
                .ignoringFields("status", "publishAt")
                .isEqualTo(draft);
        assertThat(draft.status()).as("the original is unchanged").isEqualTo(PostStatus.DRAFT);
        assertThat(draft.publishAt()).isNull();
    }

    @Test
    void a_scheduled_post_can_be_scheduled_again_with_a_new_date() {
        var first = draft(Channel.X, "Hello").scheduled(NOW.plusSeconds(60), NOW);

        var second = first.scheduled(NOW.plusSeconds(120), NOW);

        assertThat(second.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(second.publishAt()).isEqualTo(NOW.plusSeconds(120));
    }

    @Test
    void a_date_equal_to_now_is_not_in_the_future() {
        assertThatThrownBy(() -> draft(Channel.X, "Hello").scheduled(NOW, NOW))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void a_date_in_the_past_is_invalid_input() {
        assertThatThrownBy(() -> draft(Channel.X, "Hello").scheduled(NOW.minusSeconds(1), NOW))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void a_missing_date_is_invalid_input() {
        assertThatThrownBy(() -> draft(Channel.X, "Hello").scheduled(null, NOW))
                .isInstanceOf(InvalidInputException.class);
    }

    @Test
    void domain_exceptions_map_to_the_right_http_families() {
        assertThat(InvalidInputException.class).isAssignableTo(DomainException.class);
        assertThat(RequestIdReusedException.class).isAssignableTo(DomainException.class);
        assertThat(PostNotFoundException.class).isAssignableTo(NotFoundException.class);
    }
}
