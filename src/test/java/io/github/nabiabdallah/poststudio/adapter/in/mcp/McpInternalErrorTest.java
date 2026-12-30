package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import static io.github.nabiabdallah.poststudio.adapter.in.mcp.McpClient.args;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import io.github.nabiabdallah.poststudio.application.port.out.PostRepository;
import io.github.nabiabdallah.poststudio.support.TestTokens;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Failure mode "database unavailable": a generic INTERNAL answer, no partial write, and nothing about the cause
 * (class names, messages, connection details) reaches the client or the log beyond the exception's class name.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class McpInternalErrorTest {

    private static final String SECRET = "jdbc:postgresql://secret-host/db password=hunter2";

    @Autowired
    MockMvc mvc;

    @MockitoBean
    PostRepository repository;

    McpClient client;
    final String token = TestTokens.withScopes("post-studio:read", "post-studio:write");

    @BeforeEach
    void setUp() {
        client = new McpClient(mvc);
        var down = new DataAccessResourceFailureException(SECRET);
        doThrow(down).when(repository).insert(any());
        doThrow(down).when(repository).findByIdAndOwner(any(), any());
        doThrow(down).when(repository).findByIdAndOwnerForUpdate(any(), any());
        doThrow(down).when(repository).findByOwner(any(), any(), anyInt());
        doThrow(down).when(repository).updateSchedule(any(), any());
        doThrow(down).when(repository).findRequest(any(), any());
        doThrow(down).when(repository).recordRequest(any());
    }

    private void assertGenericInternal(McpClient.Reply reply, CapturedOutput output) {
        assertThat(reply.status()).isEqualTo(200);
        assertThat(reply.isError()).isTrue();
        assertThat(reply.code()).isEqualTo("INTERNAL");
        assertThat(reply.message()).isNotBlank();
        assertThat(reply.body())
                .doesNotContain("hunter2")
                .doesNotContain("secret-host")
                .doesNotContain("jdbc")
                .doesNotContain("DataAccess")
                .doesNotContain("Exception")
                .doesNotContain("org.springframework")
                .doesNotContain("\tat ");
        assertThat(output.getAll()).doesNotContain("hunter2").doesNotContain("secret-host");
    }

    @Test
    void create_post_answers_internal_when_the_database_is_unavailable(CapturedOutput output) throws Exception {
        var reply = client.call(token, "create_post", args("requestId", "r", "channel", "X", "text", "hi"));

        assertGenericInternal(reply, output);
        verify(repository, never()).insert(any());
    }

    @Test
    void get_post_answers_internal_when_the_database_is_unavailable(CapturedOutput output) throws Exception {
        var reply =
                client.call(token, "get_post", args("postId", UUID.randomUUID().toString()));

        assertGenericInternal(reply, output);
    }

    @Test
    void list_posts_answers_internal_when_the_database_is_unavailable(CapturedOutput output) throws Exception {
        assertGenericInternal(client.call(token, "list_posts", args()), output);
    }

    @Test
    void schedule_post_answers_internal_when_the_database_is_unavailable(CapturedOutput output) throws Exception {
        var reply = client.call(
                token,
                "schedule_post",
                args("requestId", "r", "postId", UUID.randomUUID().toString(), "publishAt", "2099-01-01T00:00:00Z"));

        assertGenericInternal(reply, output);
        verify(repository, never()).updateSchedule(any(), any());
    }

    @Test
    void only_the_exception_class_name_is_logged_for_an_unexpected_error(CapturedOutput output) throws Exception {
        client.call(token, "list_posts", args());

        assertThat(output.getAll()).contains("DataAccessResourceFailureException");
    }
}
