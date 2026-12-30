package io.github.nabiabdallah.poststudio.application.port.in;

import io.github.nabiabdallah.poststudio.domain.Post;
import java.util.List;

public interface ListPostsUseCase {

    List<Post> list(ListPostsCommand command);
}
