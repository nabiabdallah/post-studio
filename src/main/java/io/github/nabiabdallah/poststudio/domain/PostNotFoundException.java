package io.github.nabiabdallah.poststudio.domain;

/** No such post for this caller (also when it belongs to someone else). */
public class PostNotFoundException extends NotFoundException {
    public PostNotFoundException() {
        super("Post not found");
    }
}
