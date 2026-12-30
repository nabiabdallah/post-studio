package io.github.nabiabdallah.poststudio.application;

import io.github.nabiabdallah.poststudio.application.port.in.CreatePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.CreatePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostNotFoundException;
import io.github.nabiabdallah.poststudio.domain.RequestId;
import io.github.nabiabdallah.poststudio.domain.RequestIdReusedException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

/** Stores a DRAFT for the caller; the same (caller, requestId, input) again returns the first post. */
public class CreatePostService implements CreatePostUseCase {

    static final String OPERATION = "create_post";

    private final PostRepository posts;
    private final Clock clock;

    public CreatePostService(PostRepository posts, Clock clock) {
        this.posts = posts;
        this.clock = clock;
    }

    @Override
    public Post create(CreatePostCommand command) {
        var requestId = new RequestId(command.requestId()).value();
        var channel = Channel.parse(command.channel());
        // Validates text and length: nothing is recorded for invalid input.
        var draft = Post.draft(
                UUID.randomUUID(),
                command.owner(),
                channel,
                command.text(),
                Instant.now(clock).truncatedTo(ChronoUnit.MICROS));
        var fingerprint = Fingerprints.of(OPERATION, channel.name(), command.text());

        var existing = posts.findRequest(command.owner(), requestId);
        if (existing.isEmpty()) {
            existing = posts.recordRequest(
                    new RequestRecord(command.owner(), requestId, OPERATION, fingerprint, draft.id()));
        }
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }
        posts.insert(draft);
        return draft;
    }

    private Post replay(RequestRecord record, String fingerprint) {
        if (!OPERATION.equals(record.operation()) || !fingerprint.equals(record.fingerprint())) {
            throw new RequestIdReusedException();
        }
        return posts.findByIdAndOwner(record.postId(), record.owner()).orElseThrow(PostNotFoundException::new);
    }
}
