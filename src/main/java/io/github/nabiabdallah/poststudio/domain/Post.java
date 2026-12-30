package io.github.nabiabdallah.poststudio.domain;

import java.time.Instant;
import java.util.UUID;

/** A social media post owned by one person (the token subject). */
public record Post(
        UUID id, String owner, Channel channel, String text, PostStatus status, Instant publishAt, Instant createdAt) {

    /** Year 9999: far beyond any plan, and well inside what the database can store. */
    static final Instant LATEST_PUBLISH_AT = Instant.parse("9999-12-31T23:59:59Z");

    public static Post draft(UUID id, String owner, Channel channel, String text, Instant createdAt) {
        if (text == null || text.isBlank() || text.indexOf('\u0000') >= 0) {
            throw new InvalidInputException("The text must not be blank or contain NUL characters");
        }
        if (text.codePointCount(0, text.length()) > channel.maxLength()) {
            throw new InvalidInputException("The text is longer than the channel allows");
        }
        return new Post(id, owner, channel, text, PostStatus.DRAFT, null, createdAt);
    }

    /** A SCHEDULED copy; the date must be after {@code now}. */
    public Post scheduled(Instant publishAt, Instant now) {
        if (publishAt == null || !publishAt.isAfter(now)) {
            throw new InvalidInputException("The publication date must be in the future");
        }
        if (publishAt.isAfter(LATEST_PUBLISH_AT)) {
            throw new InvalidInputException("The publication date is too far in the future");
        }
        return new Post(id, owner, channel, text, PostStatus.SCHEDULED, publishAt, createdAt);
    }
}
