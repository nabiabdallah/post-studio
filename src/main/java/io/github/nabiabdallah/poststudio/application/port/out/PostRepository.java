package io.github.nabiabdallah.poststudio.application.port.out;

import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PostRepository {

    void insert(Post post);

    Optional<Post> findByIdAndOwner(UUID id, String owner);

    /** Like {@link #findByIdAndOwner} but locks the row until the transaction ends. */
    Optional<Post> findByIdAndOwnerForUpdate(UUID id, String owner);

    /** Newest first. {@code status} may be null (any). */
    List<Post> findByOwner(String owner, PostStatus status, int limit);

    void updateSchedule(UUID id, Instant publishAt);

    Optional<RequestRecord> findRequest(String owner, String requestId);

    /** Records the key. Empty: recorded now. Present: the key already existed, and this is the existing record. */
    Optional<RequestRecord> recordRequest(RequestRecord request);
}
