package io.github.nabiabdallah.poststudio.application;

import io.github.nabiabdallah.poststudio.application.port.in.GetPostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.GetPostUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostNotFoundException;

public class GetPostService implements GetPostUseCase {

    private final PostRepository posts;

    public GetPostService(PostRepository posts) {
        this.posts = posts;
    }

    @Override
    public Post get(GetPostCommand command) {
        return posts.findByIdAndOwner(command.postId(), command.owner()).orElseThrow(PostNotFoundException::new);
    }
}
