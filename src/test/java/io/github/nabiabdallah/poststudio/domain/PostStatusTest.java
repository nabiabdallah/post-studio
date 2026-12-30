package io.github.nabiabdallah.poststudio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Status values used by the list filter (criterion 17). */
class PostStatusTest {

    @ParameterizedTest
    @ValueSource(strings = {"DRAFT", "SCHEDULED"})
    void a_known_status_is_parsed(String name) {
        assertThat(PostStatus.parse(name)).isEqualTo(PostStatus.valueOf(name));
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "PUBLISHED", "draft", "ARCHIVED"})
    void an_unknown_or_blank_status_is_invalid_input(String name) {
        assertThatThrownBy(() -> PostStatus.parse(name)).isInstanceOf(InvalidInputException.class);
    }
}
