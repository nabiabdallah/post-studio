package io.github.nabiabdallah.poststudio.adapter.out.persistence;

import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Posts and idempotency keys in Postgres. Every statement is scoped by owner where the caller's data is read. */
public class JdbcPostRepository implements PostRepository {

    private static final String COLUMNS = "id, owner, channel, text, status, publish_at, created_at";

    private final JdbcClient jdbc;

    public JdbcPostRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void insert(Post post) {
        jdbc.sql("insert into posts (" + COLUMNS
                        + ") values (:id, :owner, :channel, :text, :status, :publishAt, :createdAt)")
                .param("id", post.id())
                .param("owner", post.owner())
                .param("channel", post.channel().name())
                .param("text", post.text())
                .param("status", post.status().name())
                .param("publishAt", timestamp(post.publishAt()))
                .param("createdAt", timestamp(post.createdAt()))
                .update();
    }

    @Override
    public Optional<Post> findByIdAndOwner(UUID id, String owner) {
        return jdbc.sql("select " + COLUMNS + " from posts where id = :id and owner = :owner")
                .param("id", id)
                .param("owner", owner)
                .query(JdbcPostRepository::post)
                .optional();
    }

    @Override
    public Optional<Post> findByIdAndOwnerForUpdate(UUID id, String owner) {
        return jdbc.sql("select " + COLUMNS + " from posts where id = :id and owner = :owner for update")
                .param("id", id)
                .param("owner", owner)
                .query(JdbcPostRepository::post)
                .optional();
    }

    @Override
    public List<Post> findByOwner(String owner, PostStatus status, int limit) {
        return jdbc.sql("select " + COLUMNS + " from posts where owner = :owner"
                        + " and (cast(:status as varchar) is null or status = :status)"
                        + " order by created_at desc, id desc limit :limit")
                .param("owner", owner)
                .param("status", status == null ? null : status.name())
                .param("limit", limit)
                .query(JdbcPostRepository::post)
                .list();
    }

    @Override
    public void updateSchedule(UUID id, Instant publishAt) {
        jdbc.sql("update posts set status = 'SCHEDULED', publish_at = :publishAt where id = :id")
                .param("publishAt", timestamp(publishAt))
                .param("id", id)
                .update();
    }

    @Override
    public Optional<RequestRecord> findRequest(String owner, String requestId) {
        return jdbc.sql("select owner, request_id, operation, fingerprint, post_id from post_requests"
                        + " where owner = :owner and request_id = :requestId")
                .param("owner", owner)
                .param("requestId", requestId)
                .query(JdbcPostRepository::request)
                .optional();
    }

    /**
     * Insert, and when the key exists (maybe committed just now by a concurrent call: the insert waits for that
     * transaction) read the winner's row with a separate statement, so it sees the winner's commit (READ COMMITTED).
     */
    @Override
    public Optional<RequestRecord> recordRequest(RequestRecord request) {
        int inserted = jdbc.sql("insert into post_requests (owner, request_id, operation, fingerprint, post_id)"
                        + " values (:owner, :requestId, :operation, :fingerprint, :postId)"
                        + " on conflict (owner, request_id) do nothing")
                .param("owner", request.owner())
                .param("requestId", request.requestId())
                .param("operation", request.operation())
                .param("fingerprint", request.fingerprint())
                .param("postId", request.postId())
                .update();
        if (inserted == 1) {
            return Optional.empty();
        }
        return Optional.of(findRequest(request.owner(), request.requestId())
                .orElseThrow(() -> new IllegalStateException("A recorded request vanished")));
    }

    private static java.sql.Timestamp timestamp(Instant instant) {
        return instant == null ? null : java.sql.Timestamp.from(instant);
    }

    private static Post post(ResultSet rs, int row) throws SQLException {
        var publishAt = rs.getTimestamp("publish_at");
        return new Post(
                rs.getObject("id", UUID.class),
                rs.getString("owner"),
                Channel.valueOf(rs.getString("channel")),
                rs.getString("text"),
                PostStatus.valueOf(rs.getString("status")),
                publishAt == null ? null : publishAt.toInstant(),
                rs.getTimestamp("created_at").toInstant());
    }

    private static RequestRecord request(ResultSet rs, int row) throws SQLException {
        return new RequestRecord(
                rs.getString("owner"),
                rs.getString("request_id"),
                rs.getString("operation"),
                rs.getString("fingerprint"),
                rs.getObject("post_id", UUID.class));
    }
}
