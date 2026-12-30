package io.github.nabiabdallah.poststudio.application;

import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostNotFoundException;
import io.github.nabiabdallah.poststudio.domain.RequestId;
import io.github.nabiabdallah.poststudio.domain.RequestIdReusedException;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Gives the caller's post a publication date (nothing is published). Lock order: the post row, then the request
 * row. Order of rules: ownership, replay, date.
 */
public class SchedulePostService implements SchedulePostUseCase {

    static final String OPERATION = "schedule_post";

    private final PostRepository posts;
    private final Clock clock;

    public SchedulePostService(PostRepository posts, Clock clock) {
        this.posts = posts;
        this.clock = clock;
    }

    @Override
    public Post schedule(SchedulePostCommand command) {
        var post = posts.findByIdAndOwnerForUpdate(command.postId(), command.owner())
                .orElseThrow(PostNotFoundException::new);
        var requestId = new RequestId(command.requestId()).value();
        if (command.publishAt() == null) {
            throw new InvalidInputException("The publication date is required");
        }
        // The database keeps microseconds: what is answered is what is stored.
        var publishAt = command.publishAt().truncatedTo(ChronoUnit.MICROS);
        var fingerprint = Fingerprints.of(OPERATION, command.postId().toString(), publishAt.toString());

        var existing = posts.findRequest(command.owner(), requestId);
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }
        var scheduled = post.scheduled(publishAt, Instant.now(clock));
        existing =
                posts.recordRequest(new RequestRecord(command.owner(), requestId, OPERATION, fingerprint, post.id()));
        if (existing.isPresent()) {
            return replay(existing.get(), fingerprint);
        }
        posts.updateSchedule(post.id(), scheduled.publishAt());
        return scheduled;
    }

    private Post replay(RequestRecord record, String fingerprint) {
        if (!OPERATION.equals(record.operation()) || !fingerprint.equals(record.fingerprint())) {
            throw new RequestIdReusedException();
        }
        return posts.findByIdAndOwner(record.postId(), record.owner()).orElseThrow(PostNotFoundException::new);
    }
}
