package io.github.nabiabdallah.poststudio.domain;

/** The caller's input breaks a rule. The message is a fixed sentence: it never repeats the input. */
public class InvalidInputException extends DomainException {
    public InvalidInputException(String message) {
        super(message);
    }
}
