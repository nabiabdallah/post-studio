# 0004. MCP server: Spring AI, stateless Streamable HTTP, Spring Security for the sign-in metadata

- Status: Accepted
- Date: 2026-12-30
- Deciders: Noel Abi Abdallah (spec 0001, approved); implemented by the factory run for issue #3

## Context
Spec 0001 needs one remote MCP server at `/mcp` that Claude and ChatGPT both use, behind OAuth, with each person
seeing only their own posts. Two instances must be able to answer consecutive calls of one client.

## Decision
- **Library:** `spring-ai-starter-mcp-server-webmvc` 2.1.1 (Spring AI BOM imported; brings the MCP Java SDK 2.2.1).
  It is the only new dependency. The service stays a servlet (blocking) application.
- **Transport:** `spring.ai.mcp.server.protocol=STATELESS`, endpoint `/mcp`. No sessions, no SSE: every request
  carries everything, so any instance can answer any call. The SDK's own input validation is switched off
  (`validateToolInputs(false)`): it answers with plain text, while the spec requires `{code, message}` results; the
  tools read their arguments strictly instead (`ToolInput`) and check the scope first.
- **Tools** are registered programmatically as `SyncToolSpecification`s (not `@McpTool`), to control title, hints,
  input and output schemas, `_meta.securitySchemes` and `isError` results.
- **Caller identity** reaches the tools through the transport context: `SecurityContextExtractor` copies the subject
  and scopes of the already authenticated request. Nothing the client sends decides who the caller is.
- **Sign-in metadata and the 401 header:** Spring Security's own support (`protectedResourceMetadata` customizer
  for the RFC 9728 document, a custom `AuthenticationEntryPoint` for `/mcp`), not
  `org.springaicommunity:mcp-server-security`. One dependency fewer, and the existing `SecurityConfig` checks (issuer,
  audience, subject, timeouts) remain the single source of truth; the community module leaves the audience check off
  by default. A small guard filter makes every other path under `/.well-known/oauth-protected-resource/` non-public.
- **Audience:** `AUTH_AUDIENCE` must equal `PUBLIC_MCP_URL` (both apps send that URL as the OAuth `resource`). They are
  separate settings: the audience check is unchanged and still refuses a blank value.
- **Malformed requests:** the SDK answers with an `McpError` body; a Jackson serializer writes the JSON-RPC error
  object instead of a serialized exception (no class names or stack trace to the client).

## Alternatives considered
- `mcp-server-security` 0.2.x: more code to review, audience check off by default.
- Stateful Streamable HTTP or SSE: needs sticky routing or a shared session store; the spec forbids SSE.
- `@McpTool` annotations: less control over schemas, hints and error results.

## Consequences
- Positive: two instances are interchangeable; small surface; checks tested end to end with real signed tokens.
- Negative: tied to the Spring AI 2.1 / MCP SDK 2.2 APIs; the tool schemas are written by hand and asserted in tests.
