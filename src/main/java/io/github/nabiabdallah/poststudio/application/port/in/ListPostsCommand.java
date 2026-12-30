package io.github.nabiabdallah.poststudio.application.port.in;

/** {@code owner} is the token subject: the use case enforces that only the owner's posts are touched. */
public record ListPostsCommand(String owner, String status, Integer limit) {}
