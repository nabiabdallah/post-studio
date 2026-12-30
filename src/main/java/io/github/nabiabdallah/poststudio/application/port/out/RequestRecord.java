package io.github.nabiabdallah.poststudio.application.port.out;

import java.util.UUID;

/** A remembered idempotency key: which operation, a fingerprint of its input, and the post it answered with. */
public record RequestRecord(String owner, String requestId, String operation, String fingerprint, UUID postId) {}
