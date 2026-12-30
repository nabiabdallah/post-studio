package io.github.nabiabdallah.poststudio.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;

import io.github.nabiabdallah.poststudio.application.port.in.CreatePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.CreatePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

/**
 * One transaction per use-case call (CLAUDE.md, Persistence): when a step fails after the idempotency key was
 * recorded, the key is rolled back with it, so the client's retry is a first request and not a phantom replay.
 */
@SpringBootTest
class UseCaseTransactionTest {

    @Autowired
    CreatePostUseCase create;

    @Autowired
    SchedulePostUseCase schedule;

    @Autowired
    JdbcClient jdbc;

    @MockitoSpyBean
    PostRepository repository;

    final String owner = "tx-owner-" + UUID.randomUUID();

    @AfterEach
    void clean() {
        jdbc.sql("delete from post_requests where owner = :owner")
                .param("owner", owner)
                .update();
        jdbc.sql("delete from posts where owner = :owner").param("owner", owner).update();
    }

    private long recordedRequests() {
        return jdbc.sql("select count(*) from post_requests where owner = :owner")
                .param("owner", owner)
                .query(Long.class)
                .single();
    }

    @Test
    void a_failed_create_leaves_no_request_record_behind() {
        doThrow(new IllegalStateException("insert failed")).when(repository).insert(any());

        assertThatThrownBy(() -> create.create(new CreatePostCommand(owner, "req-1", "X", "hello")))
                .isInstanceOf(IllegalStateException.class);

        assertThat(recordedRequests()).isZero();
    }

    @Test
    void a_failed_schedule_leaves_no_request_record_behind() {
        var postId = UUID.randomUUID();
        jdbc.sql("insert into posts (id, owner, channel, text, status, created_at)"
                        + " values (:id, :owner, 'X', 'hello', 'DRAFT', now())")
                .param("id", postId)
                .param("owner", owner)
                .update();
        doThrow(new IllegalStateException("update failed")).when(repository).updateSchedule(any(), any());

        var future = Instant.now().plus(1, ChronoUnit.DAYS);
        assertThatThrownBy(() -> schedule.schedule(new SchedulePostCommand(owner, "req-2", postId, future)))
                .isInstanceOf(IllegalStateException.class);

        assertThat(recordedRequests()).isZero();
    }
}
