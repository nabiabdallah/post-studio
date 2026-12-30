package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import io.github.nabiabdallah.poststudio.application.port.in.CreatePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.CreatePostUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.GetPostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.GetPostUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.ListPostsCommand;
import io.github.nabiabdallah.poststudio.application.port.in.ListPostsUseCase;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostCommand;
import io.github.nabiabdallah.poststudio.application.port.in.SchedulePostUseCase;
import io.github.nabiabdallah.poststudio.domain.DomainException;
import io.github.nabiabdallah.poststudio.domain.InvalidInputException;
import io.github.nabiabdallah.poststudio.domain.NotFoundException;
import io.github.nabiabdallah.poststudio.domain.Post;
import io.github.nabiabdallah.poststudio.domain.RequestIdReusedException;
import io.modelcontextprotocol.common.McpTransportContext;
import io.modelcontextprotocol.server.McpStatelessServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.spec.McpSchema.CallToolRequest;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * The four tools. Each checks its scope first, then reads its arguments strictly, then calls one use case with the
 * caller's subject. Business errors are tool results with {@code isError} and {@code {code, message}}. A result is
 * sent as structured content and as text (a summary, then the same JSON): some chat apps give the model only the text.
 */
public class PostTools {

    private static final Logger LOG = LoggerFactory.getLogger(PostTools.class);
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static final List<String> CHANNELS = List.of("LINKEDIN", "INSTAGRAM", "X");
    private static final List<String> STATUSES = List.of("DRAFT", "SCHEDULED");

    private final CreatePostUseCase create;
    private final GetPostUseCase get;
    private final ListPostsUseCase list;
    private final SchedulePostUseCase schedule;
    private final ResourceMetadata metadata;

    public PostTools(
            CreatePostUseCase create,
            GetPostUseCase get,
            ListPostsUseCase list,
            SchedulePostUseCase schedule,
            ResourceMetadata metadata) {
        this.create = create;
        this.get = get;
        this.list = list;
        this.schedule = schedule;
        this.metadata = metadata;
    }

    public List<SyncToolSpecification> specifications() {
        return List.of(
                spec(
                        "create_post",
                        "Create post",
                        "Saves a new draft post for the signed-in person; sending the same requestId and input again returns the same post.",
                        object(
                                Map.of(
                                        "requestId",
                                                string("A unique id you choose for this request, 1 to 100 characters.")
                                                        .with("minLength", 1)
                                                        .with("maxLength", 100)
                                                        .map(),
                                        "channel", enumOf(CHANNELS, "Where the post is meant to go."),
                                        "text",
                                                string(
                                                                "The post text; at most 3000 (LINKEDIN), 2200 (INSTAGRAM) or 280 (X) characters.")
                                                        .map()),
                                List.of("requestId", "channel", "text")),
                        postSchema(),
                        new ToolAnnotations("Create post", false, false, true, false, null),
                        ResourceMetadata.WRITE,
                        (caller, in) -> post(create.create(new CreatePostCommand(
                                caller.subject(), in.string("requestId"), in.string("channel"), in.string("text"))))),
                spec(
                        "get_post",
                        "Get post",
                        "Returns one of the signed-in person's posts by its id.",
                        object(
                                Map.of(
                                        "postId",
                                        string("The id of the post.")
                                                .with("format", "uuid")
                                                .map()),
                                List.of("postId")),
                        postSchema(),
                        new ToolAnnotations("Get post", true, null, null, false, null),
                        ResourceMetadata.READ,
                        (caller, in) -> post(get.get(new GetPostCommand(caller.subject(), in.uuid("postId"))))),
                spec(
                        "list_posts",
                        "List posts",
                        "Lists the signed-in person's posts, newest first, optionally only drafts or only scheduled ones.",
                        object(
                                Map.of(
                                        "status", enumOf(STATUSES, "Only posts with this status."),
                                        "limit",
                                                Map.of(
                                                        "type",
                                                        "integer",
                                                        "minimum",
                                                        1,
                                                        "maximum",
                                                        50,
                                                        "default",
                                                        20,
                                                        "description",
                                                        "How many posts to return, 1 to 50.")),
                                List.of()),
                        object(Map.of("posts", Map.of("type", "array", "items", postSchema())), List.of("posts")),
                        new ToolAnnotations("List posts", true, null, null, false, null),
                        ResourceMetadata.READ,
                        (caller, in) -> posts(list.list(
                                new ListPostsCommand(caller.subject(), in.string("status"), in.integer("limit"))))),
                spec(
                        "schedule_post",
                        "Schedule post",
                        "Gives one of the signed-in person's drafts a publication date; nothing is published, the date is only stored.",
                        object(
                                Map.of(
                                        "requestId",
                                                string("A unique id you choose for this request, 1 to 100 characters.")
                                                        .with("minLength", 1)
                                                        .with("maxLength", 100)
                                                        .map(),
                                        "postId",
                                                string("The id of the post.")
                                                        .with("format", "uuid")
                                                        .map(),
                                        "publishAt",
                                                string(
                                                                "Future date and time, ISO-8601 with an offset, e.g. 2030-05-01T09:00:00+02:00.")
                                                        .map()),
                                List.of("requestId", "postId", "publishAt")),
                        postSchema(),
                        new ToolAnnotations("Schedule post", false, false, true, false, null),
                        ResourceMetadata.WRITE,
                        (caller, in) -> post(schedule.schedule(new SchedulePostCommand(
                                caller.subject(),
                                in.string("requestId"),
                                in.uuid("postId"),
                                in.offsetDateTime("publishAt"))))));
    }

    @FunctionalInterface
    private interface Handler {
        CallToolResult handle(Caller caller, ToolInput input);
    }

    private SyncToolSpecification spec(
            String name,
            String title,
            String description,
            Map<String, Object> input,
            Map<String, Object> output,
            ToolAnnotations hints,
            String scope,
            Handler handler) {
        var tool = Tool.builder()
                .name(name)
                .title(title)
                .description(description)
                .inputSchema(input)
                .outputSchema(output)
                .annotations(hints)
                .meta(Map.of("securitySchemes", List.of(Map.of("type", "oauth2", "scopes", List.of(scope)))))
                .build();
        BiFunction<McpTransportContext, CallToolRequest, CallToolResult> call = (context, request) -> {
            try {
                var caller = Caller.from(context);
                if (!caller.has(scope)) {
                    return insufficientScope(scope);
                }
                return handler.handle(caller, new ToolInput(request.arguments()));
            } catch (InvalidInputException e) {
                return error("INVALID_INPUT", e.getMessage());
            } catch (NotFoundException e) {
                return error("POST_NOT_FOUND", "Post not found");
            } catch (RequestIdReusedException e) {
                return error("REQUEST_ID_REUSED", e.getMessage());
            } catch (DomainException e) {
                return error("INVALID_INPUT", e.getMessage());
            } catch (RuntimeException e) {
                // Class name only: messages of driver and framework exceptions can carry values (text, subject).
                LOG.error("Tool {} failed with {}", name, e.getClass().getName());
                return error("INTERNAL", "Something went wrong. Please try again.");
            }
        };
        return SyncToolSpecification.builder().tool(tool).callHandler(call).build();
    }

    private CallToolResult insufficientScope(String scope) {
        var message = "This tool needs the scope " + scope;
        var result = errorBuilder("INSUFFICIENT_SCOPE", message);
        return result.meta(Map.of("mcp/www_authenticate", List.of(metadata.insufficientScopeChallenge(scope))))
                .build();
    }

    private static CallToolResult error(String code, String message) {
        return errorBuilder(code, message).build();
    }

    private static CallToolResult.Builder errorBuilder(String code, String message) {
        return CallToolResult.builder()
                .isError(true)
                .structuredContent(Map.of("code", code, "message", message))
                .addTextContent(code + ": " + message);
    }

    private static CallToolResult post(Post post) {
        var view = view(post);
        return CallToolResult.builder()
                .structuredContent(view)
                .addTextContent("Post " + post.id() + " (" + post.channel() + ", " + post.status()
                        + (post.publishAt() == null ? "" : ", publishes at " + post.publishAt()) + ")")
                .addTextContent(JSON.writeValueAsString(view))
                .build();
    }

    private static CallToolResult posts(List<Post> posts) {
        var view = Map.of("posts", posts.stream().map(PostTools::view).toList());
        return CallToolResult.builder()
                .structuredContent(view)
                .addTextContent(posts.size() + (posts.size() == 1 ? " post" : " posts"))
                .addTextContent(JSON.writeValueAsString(view))
                .build();
    }

    private static Map<String, Object> view(Post post) {
        var view = new LinkedHashMap<String, Object>();
        view.put("id", post.id().toString());
        view.put("channel", post.channel().name());
        view.put("text", post.text());
        view.put("status", post.status().name());
        view.put("publishAt", post.publishAt() == null ? null : post.publishAt().toString());
        view.put("createdAt", post.createdAt().toString());
        return view;
    }

    // --- JSON schema helpers

    private record Prop(Map<String, Object> map) {
        Prop with(String key, Object value) {
            var copy = new LinkedHashMap<>(map);
            copy.put(key, value);
            return new Prop(copy);
        }
    }

    private static Prop string(String description) {
        return new Prop(Map.of("type", "string", "description", description));
    }

    private static Map<String, Object> enumOf(List<String> values, String description) {
        return Map.of("type", "string", "enum", values, "description", description);
    }

    private static Map<String, Object> object(Map<String, Object> properties, List<String> required) {
        var schema = new LinkedHashMap<String, Object>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", required);
        schema.put("additionalProperties", false);
        return schema;
    }

    private static Map<String, Object> postSchema() {
        return object(
                Map.of(
                        "id", Map.of("type", "string", "format", "uuid"),
                        "channel", Map.of("type", "string", "enum", CHANNELS),
                        "text", Map.of("type", "string"),
                        "status", Map.of("type", "string", "enum", STATUSES),
                        "publishAt", Map.of("type", List.of("string", "null"), "format", "date-time"),
                        "createdAt", Map.of("type", "string", "format", "date-time")),
                List.of("id", "channel", "text", "status", "publishAt", "createdAt"));
    }
}
