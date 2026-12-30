package io.github.nabiabdallah.poststudio.application.port.in;

/** {@code owner} is the token subject: the use case enforces that only the owner's posts are touched. */
public record CreatePostCommand(String owner, String requestId, String channel, String text) {}
