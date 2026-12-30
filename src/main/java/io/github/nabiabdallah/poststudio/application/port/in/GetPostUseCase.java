package io.github.nabiabdallah.poststudio.application.port.in;

import io.github.nabiabdallah.poststudio.domain.Post;

public interface GetPostUseCase {

    Post get(GetPostCommand command);
}
