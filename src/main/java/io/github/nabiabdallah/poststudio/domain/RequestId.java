package io.github.nabiabdallah.poststudio.domain;

/** A client-supplied idempotency key: 1 to 100 characters, not blank. */
public record RequestId(String value) {
    public static final int MAX_LENGTH = 100;

    public RequestId {
        if (value == null || value.isBlank() || value.length() > MAX_LENGTH || value.indexOf('\u0000') >= 0) {
            throw new InvalidInputException("The request id must have 1 to 100 characters");
        }
    }
}
