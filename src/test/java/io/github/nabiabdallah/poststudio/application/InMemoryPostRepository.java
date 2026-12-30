package io.github.nabiabdallah.poststudio.application;

import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * In-memory fake of the post store. Mirrors the contract of the real adapter: reads are scoped to the owner,
 * lists are newest first, and {@code recordRequest} claims a (owner, requestId) key atomically (empty = newly
 * recorded, otherwise the row that was already there). Not final, so a test can override one method to
 * simulate a race.
 */
class InMemoryPostRepository implements PostRepository {

    final Map<UUID, Post> posts = new LinkedHashMap<>();
    final Map<String, RequestRecord> requests = new LinkedHashMap<>();
    int scheduleUpdates;

    private static String key(String owner, String requestId) {
        return owner.length() + ":" + owner + requestId;
    }

    @Override
    public void insert(Post post) {
        if (posts.putIfAbsent(post.id(), post) != null) {
            throw new IllegalStateException("duplicate post id");
        }
    }

    @Override
    public Optional<Post> findByIdAndOwner(UUID id, String owner) {
        return Optional.ofNullable(posts.get(id)).filter(p -> p.owner().equals(owner));
    }

    @Override
    public Optional<Post> findByIdAndOwnerForUpdate(UUID id, String owner) {
        return findByIdAndOwner(id, owner);
    }

    @Override
    public List<Post> findByOwner(String owner, PostStatus status, int limit) {
        return posts.values().stream()
                .filter(p -> p.owner().equals(owner))
                .filter(p -> status == null || p.status() == status)
                .sorted(Comparator.comparing(Post::createdAt)
                        .thenComparing(Post::id)
                        .reversed())
                .limit(limit)
                .toList();
    }

    @Override
    public void updateSchedule(UUID id, Instant publishAt) {
        var post = posts.get(id);
        if (post == null) {
            throw new IllegalStateException("no such post");
        }
        scheduleUpdates++;
        posts.put(
                id,
                new Post(
                        post.id(),
                        post.owner(),
                        post.channel(),
                        post.text(),
                        PostStatus.SCHEDULED,
                        publishAt,
                        post.createdAt()));
    }

    @Override
    public Optional<RequestRecord> findRequest(String owner, String requestId) {
        return Optional.ofNullable(requests.get(key(owner, requestId)));
    }

    @Override
    public Optional<RequestRecord> recordRequest(RequestRecord record) {
        var existing = requests.get(key(record.owner(), record.requestId()));
        if (existing != null) {
            return Optional.of(existing);
        }
        requests.put(key(record.owner(), record.requestId()), record);
        return Optional.empty();
    }

    List<Post> all() {
        return new ArrayList<>(posts.values());
    }
}
