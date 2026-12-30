package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.jayway.jsonpath.Configuration;
import com.jayway.jsonpath.DocumentContext;
import com.jayway.jsonpath.JsonPath;
import com.jayway.jsonpath.Option;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.json.JsonMapper;

/**
 * A minimal stateless MCP client over MockMvc: one JSON-RPC POST per call, no session, the headers a real
 * client sends ({@code Accept: application/json, text/event-stream}).
 */
final class McpClient {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Configuration LENIENT =
            Configuration.defaultConfiguration().addOptions(Option.SUPPRESS_EXCEPTIONS);

    private final MockMvc mvc;
    private final AtomicInteger ids = new AtomicInteger();

    McpClient(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** What came back: the HTTP status, the headers of interest and the JSON-RPC body. */
    record Reply(MvcResult http, String body) {
        int status() {
            return http.getResponse().getStatus();
        }

        String header(String name) {
            return http.getResponse().getHeader(name);
        }

        DocumentContext json() {
            return JsonPath.using(LENIENT).parse(body == null || body.isBlank() ? "{}" : body);
        }

        /** The tool result (the {@code result} of a tools/call). */
        Object result() {
            return json().read("$.result");
        }

        boolean isError() {
            return Boolean.TRUE.equals(json().read("$.result.isError", Boolean.class));
        }

        String code() {
            return json().read("$.result.structuredContent.code", String.class);
        }

        String message() {
            return json().read("$.result.structuredContent.message", String.class);
        }

        Object field(String name) {
            return json().read("$.result.structuredContent." + name);
        }

        String text() {
            return json().read("$.result.content[0].text", String.class);
        }

        Object structured() {
            return json().read("$.result.structuredContent");
        }

        /** What a chat app that forwards only the text sees: the JSON block after the summary. */
        Object textAsJson() {
            return JsonPath.parse(json().read("$.result.content[1].text", String.class))
                    .read("$");
        }
    }

    Reply raw(String authorization, String body, Map<String, String> headers) throws Exception {
        var request = post("/mcp")
                .contentType(MediaType.APPLICATION_JSON)
                .accept(MediaType.APPLICATION_JSON, MediaType.TEXT_EVENT_STREAM)
                .content(body);
        if (authorization != null) {
            request.header("Authorization", authorization);
        }
        headers.forEach(request::header);
        var result = mvc.perform(request).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return new Reply(result, payload(result.getResponse().getContentAsString()));
    }

    Reply rpc(String authorization, String method, Map<String, Object> params) throws Exception {
        var message = new LinkedHashMap<String, Object>();
        message.put("jsonrpc", "2.0");
        message.put("id", ids.incrementAndGet());
        message.put("method", method);
        if (params != null) {
            message.put("params", params);
        }
        return raw(authorization, JSON.writeValueAsString(message), Map.of());
    }

    Reply call(String authorization, String tool, Map<String, Object> arguments) throws Exception {
        var params = new LinkedHashMap<String, Object>();
        params.put("name", tool);
        params.put("arguments", arguments);
        return rpc(authorization, "tools/call", params);
    }

    Reply initialize(String authorization) throws Exception {
        return rpc(
                authorization,
                "initialize",
                Map.of(
                        "protocolVersion", "2025-06-18",
                        "capabilities", Map.of(),
                        "clientInfo", Map.of("name", "test-client", "version", "1.0")));
    }

    Reply listTools(String authorization) throws Exception {
        return rpc(authorization, "tools/list", Map.of());
    }

    /** Streamable HTTP may answer as one SSE event; take its data so tests don't care which form came back. */
    private static String payload(String body) {
        var trimmed = body.stripLeading();
        if (trimmed.startsWith("event:") || trimmed.startsWith("data:") || trimmed.startsWith("id:")) {
            var data = new StringBuilder();
            for (var line : trimmed.split("\\R")) {
                if (line.startsWith("data:")) {
                    data.append(line.substring(5).stripLeading());
                }
            }
            return data.toString();
        }
        return body;
    }

    static Map<String, Object> args(Object... keyValues) {
        var map = new LinkedHashMap<String, Object>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }
}
