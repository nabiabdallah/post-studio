package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import io.modelcontextprotocol.common.McpTransportContext;
import java.util.Set;

/** Who is calling: the token subject and scopes, copied from the authenticated request into the MCP context. */
record Caller(String subject, Set<String> scopes) {

    static final String SUBJECT_KEY = "poststudio.subject";
    static final String SCOPES_KEY = "poststudio.scopes";

    @SuppressWarnings("unchecked")
    static Caller from(McpTransportContext context) {
        var subject = context.get(SUBJECT_KEY);
        var scopes = context.get(SCOPES_KEY);
        if (!(subject instanceof String s) || !(scopes instanceof Set<?>)) {
            throw new IllegalStateException("No authenticated caller in the MCP context");
        }
        return new Caller(s, (Set<String>) scopes);
    }

    boolean has(String scope) {
        return scopes.contains(scope);
    }
}
