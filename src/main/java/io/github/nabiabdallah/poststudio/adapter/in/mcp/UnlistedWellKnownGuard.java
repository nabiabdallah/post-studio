package io.github.nabiabdallah.poststudio.adapter.in.mcp;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Spring Security's metadata filter answers every path under {@code /.well-known/oauth-protected-resource/}. Only the
 * two documented paths are public: any other path gets the same 401 as a protected one.
 */
public class UnlistedWellKnownGuard extends OncePerRequestFilter {

    private final McpAuthenticationEntryPoint entryPoint;

    public UnlistedWellKnownGuard(McpAuthenticationEntryPoint entryPoint) {
        this.entryPoint = entryPoint;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        var path = request.getRequestURI();
        boolean unlisted = path.startsWith(ResourceMetadata.METADATA_PATH + "/")
                && !path.equals(ResourceMetadata.MCP_METADATA_PATH);
        if (unlisted) {
            entryPoint.commence(request, response, new AuthenticationException("Not a public path") {});
            return;
        }
        chain.doFilter(request, response);
    }
}
