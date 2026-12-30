package io.github.nabiabdallah.poststudio.domain;

/** Where a post is meant to go, with this product's own text limit (in Unicode code points). */
public enum Channel {
    LINKEDIN(3000),
    INSTAGRAM(2200),
    X(280);

    private final int maxLength;

    Channel(int maxLength) {
        this.maxLength = maxLength;
    }

    public int maxLength() {
        return maxLength;
    }

    public static Channel parse(String value) {
        if (value != null) {
            for (var channel : values()) {
                if (channel.name().equals(value)) {
                    return channel;
                }
            }
        }
        throw new InvalidInputException("Unknown channel");
    }
}
