package io.github.nabiabdallah.poststudio.domain;

/** A request id was sent again with different input. */
public class RequestIdReusedException extends DomainException {
    public RequestIdReusedException() {
        super("This request id was already used with different input");
    }
}
