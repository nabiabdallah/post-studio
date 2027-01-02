# Post Studio

A connector that lets people save and schedule social media posts from inside **Claude** or **ChatGPT**. Both apps use
the same address and the same Java backend, and each person signs in to their own account.

> "Save this as a LinkedIn draft, then schedule it for Monday at 9."

The chat app writes the text. Post Studio checks who is calling, stores the post for that person and returns it. It
never publishes anything: a scheduled post is a stored date.

**Status:** a working demo, not a hosted product. The automated tests call it the way a chat app does, over HTTP. It
hasn't been connected to the live Claude and ChatGPT apps yet.

## What it can do

| Tool | What it does | Permission |
|---|---|---|
| `create_post` | Saves a draft for LinkedIn, Instagram or X | write |
| `get_post` | Returns one post | read |
| `list_posts` | Lists the person's posts, newest first | read |
| `schedule_post` | Sets or changes the publishing date | write |

## How it handles the hard parts

- **Sign-in.** An identity provider such as Auth0 signs people in (OAuth 2). The service stores no passwords; it checks
  the token's signature, issuer, audience and expiry on every call
  ([decision](docs/adr/0003-oauth2-resource-server-jwt.md)).
- **Privacy between people.** Someone else's post gets the same answer as one that doesn't exist.
- **Repeated calls.** Chat apps can send the same call twice. A request id makes the second one return the first result
  instead of saving a duplicate, even when both arrive at once
  ([decision](docs/adr/0005-request-key-idempotency-and-locking.md)).
- **Errors the model can act on.** Each problem comes back with a clear code, such as `POST_NOT_FOUND`.

## Built with

Java 21, Spring Boot 4, Spring AI's MCP server (stateless Streamable HTTP), PostgreSQL and Flyway. Business rules are
kept apart from MCP, Spring and SQL, and a test fails the build if that line is crossed.

Start reading at
[`PostTools`](src/main/java/io/github/nabiabdallah/poststudio/adapter/in/mcp/PostTools.java) (the four tools), then
[`SchedulePostService`](src/main/java/io/github/nabiabdallah/poststudio/application/SchedulePostService.java) (the
richest business rule).

## How it was built

With my own AI pipeline, [claude-factory](https://github.com/nabiabdallah/claude-factory), and my approval at each gate:

1. I approve a written [specification](docs/specs/0001-post-studio-connector.md) with numbered acceptance criteria.
2. AI agents plan the work, write the tests first, then the code.
3. CI runs the tests, the architecture rules, a coverage floor and security scans, and a separate AI reviewer reads the
   change.
4. Changes to production code are merged only on my approval.

## Run it locally

You need Java 21, Docker for the database, an identity provider, and a GitHub token with `read:packages` in
`~/.m2/settings.xml`, because the shared build settings come from GitHub Packages
([details](docs/operations.md#working-on-it-with-the-factory)).

```bash
docker compose up -d
export AUTH_ISSUER_URI=https://your-provider.example/
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

| Setting | Meaning |
|---|---|
| `AUTH_ISSUER_URI` | The identity provider's address, exactly as it appears in its tokens. Required. |
| `PUBLIC_MCP_URL` | The address typed into Claude or ChatGPT, path included. The `local` profile uses `http://localhost:8080/mcp`. |
| `AUTH_AUDIENCE` | Leave it unset: it follows `PUBLIC_MCP_URL`, and the service refuses to start with any other value. |

The chat apps can't reach `localhost`, so trying it in them needs an https tunnel to port 8080.

## More

- [Running and developing it](docs/operations.md): runtime, image, deployment, build rules
- [Design decisions](docs/adr/)
- Planned next: [credits, with Stripe in test mode](docs/specs/0002-credits-with-stripe-test-mode.md)
