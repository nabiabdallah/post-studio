package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import io.modelcontextprotocol.spec.McpError;
import tools.jackson.core.JsonGenerator;
import tools.jackson.databind.SerializationContext;
import tools.jackson.databind.ser.std.StdSerializer;

/**
 * A malformed MCP request is answered by the SDK with an {@link McpError} as the body. Serialized as a bean it would
 * show class names and a stack trace; this writes the JSON-RPC error object that MCP defines instead.
 */
public class McpErrorSerializer extends StdSerializer<McpError> {

    public McpErrorSerializer() {
        super(McpError.class);
    }

    @Override
    public void serialize(McpError error, JsonGenerator generator, SerializationContext context) {
        var rpc = error.getJsonRpcError();
        generator.writeStartObject();
        generator.writeStringProperty("jsonrpc", "2.0");
        generator.writeNullProperty("id");
        generator.writeObjectPropertyStart("error");
        generator.writeNumberProperty("code", rpc.code());
        generator.writeStringProperty("message", rpc.message());
        generator.writeEndObject();
        generator.writeEndObject();
    }
}
