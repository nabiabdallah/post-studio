# Spec: Post Studio connector

- Status: Approved
- Owner: Noel Abi Abdallah
- Related ADRs: the ADRs written by `add-postgres` and `add-resource-server`; one new ADR for the MCP library choice

## Problem
A person who works in Claude or ChatGPT wants to save the social media posts they write there, see them again
later and give them a publishing date, without leaving the chat. This service is also a public demo: it must show
that one Java backend can serve both chat apps, with each person signed in to their own account.

## Scope
**In:**
- One remote MCP server over HTTP at `/mcp`, used unchanged by Claude and ChatGPT.
- Sign-in through an external identity provider; this service only checks tokens.
- Four tools: `create_post`, `get_post`, `list_posts`, `schedule_post`.
- Posts stored in Postgres, each owned by one person.

**Out (explicitly not doing):**
- Publishing to any social network. "Scheduled" is a stored date; nothing is sent.
- Writing the text. The chat model writes it, this service stores it, so there are no AI costs.
- Editing or deleting posts, images, teams or shared posts.
- Credits and Stripe (spec 0002). An in-chat visual preview (a later spec).
- Issuing tokens, storing passwords, or any login page.
- Any always-on or public hosting: the factory builds the service on GitHub; for now it runs on the owner's
  laptop only.
- Grok, and submission to the Claude or ChatGPT directories.

## Contract

### Endpoints
| Endpoint | Token | Purpose |
|---|---|---|
| `/mcp` | required | MCP over Streamable HTTP, stateless. The deprecated SSE transport is not offered. |
| `GET /.well-known/oauth-protected-resource/mcp` | public | Protected resource metadata (RFC 9728) |
| `GET /.well-known/oauth-protected-resource` | public | The same document |

Metadata document:
```json
{
  "resource": "<PUBLIC_MCP_URL>",
  "authorization_servers": ["<AUTH_ISSUER_URI>"],
  "scopes_supported": ["post-studio:read", "post-studio:write"]
}
```
`PUBLIC_MCP_URL` is configuration: the exact https URL a person types into Claude or ChatGPT, path included.
`AUTH_AUDIENCE` defaults to the same value, because both apps send that URL as the OAuth `resource`. The service
refuses to start with a different one.

A request to `/mcp` without a valid token gets status 401 and this header (never status 200 with an error inside):
```
WWW-Authenticate: Bearer resource_metadata="<origin of PUBLIC_MCP_URL>/.well-known/oauth-protected-resource/mcp", scope="post-studio:read post-studio:write"
```

### Types
- `channel`: `LINKEDIN` | `INSTAGRAM` | `X`
- `status`: `DRAFT` | `SCHEDULED`
- `Post`: `{ id: UUID, channel, text, status, publishAt: ISO-8601 UTC or null, createdAt: ISO-8601 UTC }`

Maximum text length in characters: `LINKEDIN` 3000, `INSTAGRAM` 2200, `X` 280. These are this product's own limits.

### Tools
| Tool | Input | Output | Scope | Hints |
|---|---|---|---|---|
| `create_post` | `requestId` (string, 1 to 100), `channel`, `text` | `Post` | `post-studio:write` | not read-only, not destructive, idempotent |
| `get_post` | `postId` (UUID) | `Post` | `post-studio:read` | read-only |
| `list_posts` | `status` (optional), `limit` (optional, 1 to 50, default 20) | `{ posts: Post[] }`, newest first | `post-studio:read` | read-only |
| `schedule_post` | `requestId`, `postId`, `publishAt` (ISO-8601 with offset) | `Post` | `post-studio:write` | not read-only, not destructive, idempotent |

Every tool has a title, a one-sentence description, input and output schemas, and returns the result both as
structured content and as text: a short readable summary, then the same JSON, because some chat apps pass only the
text to the model. The description of `schedule_post` says that nothing is published.

For ChatGPT, each tool declares an `oauth2` security scheme with its scope. An insufficient-scope result carries
`_meta["mcp/www_authenticate"]` with a Bearer challenge containing `resource_metadata`, `error` and
`error_description`.

### Errors
Business errors are MCP tool results with `isError: true` and structured content `{ code, message }`. Codes:
`INVALID_INPUT`, `POST_NOT_FOUND`, `REQUEST_ID_REUSED`, `INSUFFICIENT_SCOPE`, `INTERNAL`.

## Authorization
- Every call to `/mcp` needs a valid token with at least `post-studio:read`, including listing the tools.
- All MCP calls are HTTP POST, so the default "POST needs write" rule from `add-resource-server` can't be used for
  `/mcp`. `/mcp` requires `post-studio:read`; each tool then checks the scope in the table above. All other paths
  keep the default rule. Only the two metadata paths become public.
- A post belongs to the token subject (`sub`) that created it. The subject is passed from the MCP adapter in the
  command, and the use case enforces it.
- Another person's post answers exactly like one that doesn't exist: `POST_NOT_FOUND`.

## Acceptance criteria
**Connecting**
1. Given no token, when `/mcp` is called, then the answer is 401 with the `WWW-Authenticate` header above.
2. Given a token that is expired, from another issuer, or with another audience, when `/mcp` is called, then the
   answer is 401 with the same header.
3. Given no token, when either metadata path is read, then the answer is 200 with the document above.
4. Given a blank or non-https `PUBLIC_MCP_URL` (http is allowed for localhost only), then the service doesn't start.
5. Given a valid token, when an MCP client initializes and lists the tools, then it gets exactly the four tools,
   each with title, description, schemas, hints and security scheme.
6. Given two running instances, when consecutive calls from one client reach different instances, then both succeed.

**Creating**
7. Given a valid input, when `create_post` is called, then a `DRAFT` owned by the caller is stored and returned.
8. Given text exactly at the channel's limit, then the post is stored; one character more is `INVALID_INPUT`.
9. Given blank text, an unknown channel or a missing `requestId`, then the result is `INVALID_INPUT` and nothing
   is stored.
10. Given the same caller, `requestId` and input again, then the original post is returned and only one is stored.
11. Given the same caller and `requestId` with different input, then the result is `REQUEST_ID_REUSED`.
12. Given another caller using the same `requestId`, then a separate post is created for them.
13. Given two identical `create_post` calls at the same moment, then one post is stored and both get it.

**Reading**
14. Given the caller's own post, when `get_post` is called, then it is returned.
15. Given an unknown id or another caller's post, when `get_post` is called, then both give the same
    `POST_NOT_FOUND` result.
16. Given posts from two callers, when `list_posts` is called, then only the caller's are returned, newest first.
17. Given a `status` filter or a `limit`, then the list respects it; a limit outside 1 to 50 is `INVALID_INPUT`.

**Scheduling**
18. Given the caller's `DRAFT` and a future date, when `schedule_post` is called, then the post is `SCHEDULED` with
    `publishAt` in UTC.
19. Given a date that is not in the future, or has no offset, then the result is `INVALID_INPUT` and the post is
    unchanged.
20. Given a post that is already `SCHEDULED`, when a new `requestId` and date are sent, then the date is replaced.
21. Given another caller's post, when `schedule_post` is called, then the result is `POST_NOT_FOUND` and the post
    is unchanged.
22. Criteria 10 to 13 hold for `schedule_post` too: a repeat changes nothing, and a reused `requestId` with
    different input is refused.

**Scopes and privacy**
23. Given a token with only `post-studio:read`, when `create_post` or `schedule_post` is called, then the result is
    `INSUFFICIENT_SCOPE` with the challenge described above, and nothing changes.
24. Given any call, successful or failed, then logs, metrics and spans contain no token, subject or post text.

## Failure modes
- Invalid input, unknown post, repeated request, another person's data: criteria 8 to 12, 15, 17, 19, 21, 22.
- Database unavailable: `INTERNAL` with a generic message, no partial write, readiness turns red.
- Identity provider unreachable while its keys are needed: the request is refused with 401 within the existing
  3-second timeout.
- Unexpected error: `INTERNAL` with a generic message. No stack trace or class name reaches the client.
- Malformed MCP request: the protocol error defined by MCP, not a 500.

## Rollout
New service and a new schema, so no older version has to survive the change. Expand/contract from the next release on.

Before the build, on `main` with CI green:
1. The repository exists, provisioned by the factory's `new-service.yml` (name `post-studio`, package
   `io.github.nabiabdallah.poststudio`).
2. A merged pull request with the output of `add-postgres` and `add-resource-server`, and this spec. The unattended
   runner can't do this step, because both change `CLAUDE.md`, a file it may not touch.

The build is then started by the label `factory:build` on an issue that names this spec. The service is not
registered with the cluster and needs no public address. On the laptop, `PUBLIC_MCP_URL` is
`http://localhost:8080/mcp`.

After the build, by the owner, because no automated test can prove it:
1. Run it on the laptop with the local database from `compose.yaml` and call the four tools with an MCP client on
   the same machine.
2. When wanted, open a temporary https tunnel to port 8080 only (never the management port), set `PUBLIC_MCP_URL`
   and `AUTH_AUDIENCE` to its URL, connect it in Claude and in ChatGPT, create a post in one and read it back in
   the other with the same account. Close the tunnel afterwards. It works only while the laptop is on.

## Non-functional
- `./mvnw verify` passes with factory-parent 2.2.2 (Spring Boot 4.2.1), with no Enforcer or coverage exclusion.
- Libraries: Spring AI 2.1.x (built on Spring Boot 4.2) with `spring-ai-starter-mcp-server-webmvc`. The plan
  chooses between Spring Security's own support and `org.springaicommunity:mcp-server-security` 0.2.x for the
  metadata and the 401 header, and records it in the ADR. The community module leaves audience checks off by
  default; the audience check must stay on whichever is chosen.
- The MCP adapter lives in `adapter/in/mcp` and calls `port/in` only. No MCP or Spring AI type appears in `domain`
  or `application`.
- 95% of tool calls answer within 500 ms on the server, with 1,000 posts for the caller.
- Stored personal data: the subject and the post text. No email or name. Demo data may be wiped at any time.
- Identity provider: any https issuer, set by configuration only. Auth0 is the first one to try; no Auth0-specific
  code. Tests use the factory's local stand-in issuer, so the build needs no account.

## Open questions
- none
