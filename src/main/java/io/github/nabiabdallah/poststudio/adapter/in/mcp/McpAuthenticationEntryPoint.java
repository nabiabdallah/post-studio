package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;

/** 401 with the challenge MCP clients use to find the sign-in server. Status 401, never 200 with an error inside. */
public class McpAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final ResourceMetadata metadata;

    public McpAuthenticationEntryPoint(ResourceMetadata metadata) {
        this.metadata = metadata;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException e) {
        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
        response.setHeader(HttpHeaders.WWW_AUTHENTICATE, metadata.unauthorizedChallenge());
    }
}
