package io.github.nabiabdallah.poststudio.domain;

public enum PostStatus {
    DRAFT,
    SCHEDULED;

    public static PostStatus parse(String value) {
        for (var status : values()) {
            if (status.name().equals(value)) {
                return status;
            }
        }
        throw new InvalidInputException("Unknown status");
    }
}
