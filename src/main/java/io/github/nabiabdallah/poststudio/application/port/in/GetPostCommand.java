package io.github.nabiabdallah.poststudio.application.port.in;

import java.util.UUID;

/** {@code owner} is the token subject: the use case enforces that only the owner's posts are touched. */
public record GetPostCommand(String owner, UUID postId) {}
