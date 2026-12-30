package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import java.net.URI;
import java.util.List;
import java.util.Map;

/** What this server tells clients about itself (RFC 9728) and the challenge strings derived from it. */
public record ResourceMetadata(String resource, String issuer) {

    public static final String READ = "post-studio:read";
    public static final String WRITE = "post-studio:write";
    public static final String METADATA_PATH = "/.well-known/oauth-protected-resource";
    public static final String MCP_METADATA_PATH = METADATA_PATH + "/mcp";

    public String metadataUrl() {
        var uri = URI.create(resource);
        var origin = uri.getScheme() + "://" + uri.getRawAuthority();
        return origin + MCP_METADATA_PATH;
    }

    /** Header of every 401 on /mcp. */
    public String unauthorizedChallenge() {
        return "Bearer resource_metadata=\"" + metadataUrl() + "\", scope=\"" + READ + " " + WRITE + "\"";
    }

    String insufficientScopeChallenge(String scope) {
        return "Bearer resource_metadata=\"" + metadataUrl() + "\", error=\"insufficient_scope\","
                + " error_description=\"This tool needs the scope " + scope + "\", scope=\"" + scope + "\"";
    }

    public Map<String, Object> document() {
        return Map.of(
                "resource", resource,
                "authorization_servers", List.of(issuer),
                "scopes_supported", List.of(READ, WRITE));
    }
}
