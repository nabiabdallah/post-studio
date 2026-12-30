package io.github.nabiabdallah.poststudio.adapter.out.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.nabiabdallah.poststudio.application.CreatePostService;
import io.github.nabiabdallah.poststudio.application.SchedulePostService;
import io.github.nabiabdallah.poststudio.application.port.in.CreatePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.CreatePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.application.port.out.RequestRecord;
import io.github.nabiabdallah.poststudio.config.TransactionalUseCases;
import io.github.nabiabdallah.poststudio.domain.Channel;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.PostStatus;
import io.github.nabiabdallah.poststudio.support.DbLocks;
import io.github.nabiabdallah.poststudio.support.PostgresTest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.sql.DataSource;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Criteria 13 and 22 against real Postgres with real commits. The overlap is forced, never left to timing:
 * create_post pauses the first call right after it claimed the request id (decorator around the port) and waits
 * until Postgres shows the second call blocked on that claim; schedule_post holds the post row lock in the test's
 * own transaction until both calls wait for it. Deadlock-freedom is asserted as "no SQLState 40P01".
 */
@PostgresTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class JdbcPostConcurrencyTest {

    private static final long SAFETY_SECONDS = DbLocks.SAFETY_TIMEOUT.toSeconds();

    @Autowired
    JdbcClient jdbc;

    @Autowired
    DataSource dataSource;

    @Autowired
    PlatformTransactionManager transactionManager;

    private final String owner = "owner-" + UUID.randomUUID();
    private ExecutorService pool;
    private JdbcPostRepository repository;

    @BeforeEach
    void setUp() {
        repository = new JdbcPostRepository(jdbc);
        pool = Executors.newFixedThreadPool(3);
    }

    @AfterEach
    void cleanUp() {
        pool.shutdownNow();
        jdbc.sql("delete from posts where owner = :owner").param("owner", owner).update();
        jdbc.sql("delete from post_requests where owner = :owner")
                .param("owner", owner)
                .update();
    }

    private CreatePostUseCase createUseCase(PostRepository port) {
        return TransactionalUseCases.wrap(
                CreatePostUseCase.class, new CreatePostService(port, Clock.systemUTC()), transactionManager);
    }

    private SchedulePostUseCase scheduleUseCase() {
        return TransactionalUseCases.wrap(
                SchedulePostUseCase.class, new SchedulePostService(repository, Clock.systemUTC()), transactionManager);
    }

    private int count(String table) {
        return jdbc.sql("select count(*) from " + table + " where owner = :owner")
                .param("owner", owner)
                .query(Integer.class)
                .single();
    }

    private static Throwable failureOf(Future<?> future) throws InterruptedException {
        try {
            future.get(SAFETY_SECONDS, TimeUnit.SECONDS);
            return null;
        } catch (ExecutionException e) {
            return e.getCause();
        } catch (java.util.concurrent.TimeoutException e) {
            throw new AssertionError("call did not finish within the safety timeout", e);
        }
    }

    private static void assertNoDeadlock(Throwable failure) {
        assertThat(DbLocks.sqlStates(failure)).doesNotContain("40P01");
    }

    /** Pauses the first call that wins the request claim, until the test lets it go (optionally failing it). */
    private static final class PauseAfterClaim implements PostRepository {
        private final PostRepository delegate;
        private final AtomicBoolean paused = new AtomicBoolean();
        final CountDownLatch claimed = new CountDownLatch(1);
        final CountDownLatch release = new CountDownLatch(1);
        volatile boolean failAfterRelease;

        PauseAfterClaim(PostRepository delegate) {
            this.delegate = delegate;
        }

        @Override
        public Optional<RequestRecord> recordRequest(RequestRecord record) {
            var result = delegate.recordRequest(record);
            if (result.isEmpty() && paused.compareAndSet(false, true)) {
                claimed.countDown();
                try {
                    if (!release.await(SAFETY_SECONDS, TimeUnit.SECONDS)) {
                        throw new AssertionError("the paused call was never released");
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(e);
                }
                if (failAfterRelease) {
                    throw new IllegalStateException("simulated failure of the first call");
                }
            }
            return result;
        }

        @Override
        public void insert(Post post) {
            delegate.insert(post);
        }

        @Override
        public Optional<Post> findByIdAndOwner(UUID id, String owner) {
            return delegate.findByIdAndOwner(id, owner);
        }

        @Override
        public Optional<Post> findByIdAndOwnerForUpdate(UUID id, String owner) {
            return delegate.findByIdAndOwnerForUpdate(id, owner);
        }

        @Override
        public List<Post> findByOwner(String owner, PostStatus status, int limit) {
            return delegate.findByOwner(owner, status, limit);
        }

        @Override
        public void updateSchedule(UUID id, Instant publishAt) {
            delegate.updateSchedule(id, publishAt);
        }

        @Override
        public Optional<RequestRecord> findRequest(String owner, String requestId) {
            return delegate.findRequest(owner, requestId);
        }
    }

    @Test
    void two_identical_creates_at_the_same_moment_store_one_post_and_both_get_it() throws Exception {
        var gate = new PauseAfterClaim(repository);
        var useCase = createUseCase(gate);
        var command = new CreatePostCommand(owner, "req-1", "X", "Hello");

        var first = pool.submit(() -> useCase.create(command));
        assertThat(gate.claimed.await(SAFETY_SECONDS, TimeUnit.SECONDS)).isTrue();
        var second = pool.submit(() -> useCase.create(command));
        // The second call is now stuck on the first call's uncommitted claim of the same request id.
        DbLocks.awaitLockWaiters(jdbc, 1, "%post_requests%");
        gate.release.countDown();

        assertThat(failureOf(first)).isNull();
        assertThat(failureOf(second)).isNull();
        var one = first.get();
        var two = second.get();
        assertThat(two).isEqualTo(one);
        assertThat(count("posts")).isEqualTo(1);
        assertThat(count("post_requests")).isEqualTo(1);
        assertThat(repository.findByIdAndOwner(one.id(), owner)).contains(one);
    }

    @Test
    void no_deadlock_when_identical_creates_collide() throws Exception {
        var gate = new PauseAfterClaim(repository);
        var useCase = createUseCase(gate);
        var command = new CreatePostCommand(owner, "req-1", "X", "Hello");

        var first = pool.submit(() -> useCase.create(command));
        assertThat(gate.claimed.await(SAFETY_SECONDS, TimeUnit.SECONDS)).isTrue();
        var second = pool.submit(() -> useCase.create(command));
        DbLocks.awaitLockWaiters(jdbc, 1, "%post_requests%");
        gate.release.countDown();

        assertNoDeadlock(failureOf(first));
        assertNoDeadlock(failureOf(second));
    }

    @Test
    void a_waiting_identical_create_with_different_text_is_refused_after_the_first_commits() throws Exception {
        var gate = new PauseAfterClaim(repository);
        var useCase = createUseCase(gate);

        var first = pool.submit(() -> useCase.create(new CreatePostCommand(owner, "req-1", "X", "Hello")));
        assertThat(gate.claimed.await(SAFETY_SECONDS, TimeUnit.SECONDS)).isTrue();
        var second = pool.submit(() -> useCase.create(new CreatePostCommand(owner, "req-1", "X", "Different")));
        DbLocks.awaitLockWaiters(jdbc, 1, "%post_requests%");
        gate.release.countDown();

        assertThat(failureOf(first)).isNull();
        assertThat(failureOf(second))
                .isInstanceOf(io.github.nabiabdallah.poststudio.domain.RequestIdReusedException.class);
        assertThat(count("posts")).isEqualTo(1);
        assertThat(repository.findByOwner(owner, null, 10))
                .extracting(Post::text)
                .containsExactly("Hello");
    }

    @Test
    void when_the_first_create_fails_the_waiting_identical_create_goes_through_and_a_retry_replays() throws Exception {
        var gate = new PauseAfterClaim(repository);
        gate.failAfterRelease = true;
        var useCase = createUseCase(gate);
        var command = new CreatePostCommand(owner, "req-1", "X", "Hello");

        var first = pool.submit(() -> useCase.create(command));
        assertThat(gate.claimed.await(SAFETY_SECONDS, TimeUnit.SECONDS)).isTrue();
        var second = pool.submit(() -> useCase.create(command));
        DbLocks.awaitLockWaiters(jdbc, 1, "%post_requests%");
        gate.release.countDown();

        assertThat(failureOf(first)).isInstanceOf(IllegalStateException.class);
        assertThat(failureOf(second)).isNull();
        var stored = second.get();
        assertThat(count("posts")).as("the failed call left nothing behind").isEqualTo(1);
        assertThat(useCase.create(command))
                .as("retrying later replays the result")
                .isEqualTo(stored);
        assertThat(count("posts")).isEqualTo(1);
    }

    @Test
    void two_identical_schedules_at_the_same_moment_change_the_post_once_and_both_get_the_result() throws Exception {
        var post = Post.draft(UUID.randomUUID(), owner, Channel.X, "Hello", Instant.now());
        repository.insert(post);
        var when = Instant.now().plusSeconds(86_400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var useCase = scheduleUseCase();
        var command = new SchedulePostCommand(owner, "req-1", post.id(), when);

        Future<Post> first;
        Future<Post> second;
        try (var held = DbLocks.hold(dataSource, "select id from posts where id = ? for update", post.id())) {
            first = pool.submit(() -> useCase.schedule(command));
            second = pool.submit(() -> useCase.schedule(command));
            // Both calls queue up on the post row before either may proceed.
            DbLocks.awaitLockWaiters(jdbc, 2, "%posts%");
        }

        assertNoDeadlock(failureOf(first));
        assertNoDeadlock(failureOf(second));
        assertThat(failureOf(first)).isNull();
        assertThat(failureOf(second)).isNull();
        assertThat(first.get()).isEqualTo(second.get());
        assertThat(first.get().status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(count("post_requests")).isEqualTo(1);
        var stored = repository.findByIdAndOwner(post.id(), owner).orElseThrow();
        assertThat(stored.publishAt()).isEqualTo(first.get().publishAt());
    }

    @Test
    void two_schedules_with_different_request_ids_on_one_post_both_succeed_and_the_last_write_wins() throws Exception {
        var post = Post.draft(UUID.randomUUID(), owner, Channel.X, "Hello", Instant.now());
        repository.insert(post);
        var useCase = scheduleUseCase();
        var dateA = Instant.now().plusSeconds(86_400).truncatedTo(java.time.temporal.ChronoUnit.MICROS);
        var dateB = Instant.now().plusSeconds(172_800).truncatedTo(java.time.temporal.ChronoUnit.MICROS);

        Future<Post> first;
        Future<Post> second;
        try (var held = DbLocks.hold(dataSource, "select id from posts where id = ? for update", post.id())) {
            first = pool.submit(() -> useCase.schedule(new SchedulePostCommand(owner, "req-a", post.id(), dateA)));
            second = pool.submit(() -> useCase.schedule(new SchedulePostCommand(owner, "req-b", post.id(), dateB)));
            DbLocks.awaitLockWaiters(jdbc, 2, "%posts%");
        }

        assertNoDeadlock(failureOf(first));
        assertNoDeadlock(failureOf(second));
        assertThat(failureOf(first)).isNull();
        assertThat(failureOf(second)).isNull();
        assertThat(count("post_requests")).isEqualTo(2);
        var stored = repository.findByIdAndOwner(post.id(), owner).orElseThrow();
        assertThat(stored.status()).isEqualTo(PostStatus.SCHEDULED);
        assertThat(stored.publishAt()).isIn(dateA, dateB);
    }

    @Test
    void a_schedule_of_another_callers_post_waits_on_nothing_it_may_not_see() throws Exception {
        var post = Post.draft(UUID.randomUUID(), owner, Channel.X, "Hello", Instant.now());
        repository.insert(post);
        var useCase = scheduleUseCase();

        var failure = pool.submit(() -> useCase.schedule(new SchedulePostCommand(
                "intruder-" + owner, "req-1", post.id(), Instant.now().plusSeconds(60))));

        assertThat(failureOf(failure))
                .isInstanceOf(io.github.nabiabdallah.poststudio.domain.PostNotFoundException.class);
        assertThat(repository.findByIdAndOwner(post.id(), owner).orElseThrow().status())
                .isEqualTo(PostStatus.DRAFT);
        assertThat(jdbc.sql("select count(*) from post_requests where owner = :o")
                        .param("o", "intruder-" + owner)
                        .query(Integer.class)
                        .single())
                .isZero();
    }
}
