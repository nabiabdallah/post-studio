package io.github.nabiabdallah.poststudio.application;

import io.github.nabiabdallah.poststudio.application.port.in.ListPostsCommand;
import io.github.nabiabdallah.poststudio.application.port.in.ListPostsUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import java.util.List;

public class ListPostsService implements ListPostsUseCase {

    static final int DEFAULT_LIMIT = 20;
    static final int MAX_LIMIT = 50;

    private final PostRepository posts;

    public ListPostsService(PostRepository posts) {
        this.posts = posts;
    }

    @Override
    public List<Post> list(ListPostsCommand command) {
        int limit = command.limit() == null ? DEFAULT_LIMIT : command.limit();
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new InvalidInputException("The limit must be between 1 and 50");
        }
        var status = command.status() == null ? null : PostStatus.parse(command.status());
        return posts.findByOwner(command.owner(), status, limit);
    }
}
