package io.github.nabiabdallah.poststudio.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;

/** Channels and their own text limits (criteria 8, 9). */
class ChannelTest {

    @ParameterizedTest
    @CsvSource({"LINKEDIN,3000", "INSTAGRAM,2200", "X,280"})
    void each_channel_has_its_own_maximum_text_length(Channel channel, int max) {
        assertThat(channel.maxLength()).isEqualTo(max);
    }

    @Test
    void there_are_exactly_three_channels() {
        assertThat(Channel.values()).containsExactly(Channel.LINKEDIN, Channel.INSTAGRAM, Channel.X);
    }

    @ParameterizedTest
    @CsvSource({"LINKEDIN,LINKEDIN", "INSTAGRAM,INSTAGRAM", "X,X"})
    void a_known_channel_name_is_parsed(String name, Channel expected) {
        assertThat(Channel.parse(name)).isEqualTo(expected);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {" ", "FACEBOOK", "linkedin", "Linkedin", " X", "TIKTOK", "X "})
    void an_unknown_blank_or_missing_channel_is_invalid_input(String name) {
        assertThatThrownBy(() -> Channel.parse(name)).isInstanceOf(InvalidInputException.class);
    }

    @Test
    void the_error_message_does_not_echo_the_input() {
        assertThatThrownBy(() -> Channel.parse("SECRET-CHANNEL-VALUE"))
                .isInstanceOf(InvalidInputException.class)
                .message()
                .doesNotContain("SECRET-CHANNEL-VALUE");
    }
}
