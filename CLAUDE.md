# Service — Agent Guide

Spring Boot service, Java 21, Maven wrapper. Hexagonal (ports & adapters) architecture.
Pipeline (agents, skills, hooks) comes from the `java-pipeline` plugin — not from this repo's `.claude/`.

## Commands
- Build + all gates: `mvnw-sandboxed -q verify` (plugin helper: `./mvnw` + sandbox proxy; same args)
- Unit tests only: `mvnw-sandboxed -q test`
- One test class: `mvnw-sandboxed -q test -Dtest=ErrorHandlerTest`
- Format: `mvnw-sandboxed -q spotless:apply`
- Run locally: `./mvnw spring-boot:run -Dspring-boot.run.profiles=local` (plain-text logs; default is ECS JSON)
- Actuator on management port 8081 only: probes `/actuator/health/liveness|readiness`, `/actuator/prometheus`.
  Metrics/spans use URI templates, never raw paths; don't add raw ids as tags or span attributes (ADR 0014).

- Image: built and pushed by CI on `main` only (Jib); don't add a Dockerfile. Manifests: `deploy/k8s/` (base +
  `overlays/staging|prod`); deploying = a PR setting an overlay's `newTag` to a commit on `main`. Never `main`/`latest`.

## Architecture (enforced by `ArchitectureTest` — the build fails if you break it)
```
io.github.nabiabdallah.poststudio
├── domain/                  pure Java: entities, value objects, domain exceptions. NO framework imports.
├── application/
│   ├── port/in/             use-case interfaces + command/result records
│   ├── port/out/            interfaces the app needs (repositories, gateways, clocks)
│   └── *Service             use-case implementations. NO Spring, NO adapter imports.
├── adapter/in/web/          REST controllers → call port/in only. ErrorHandler lives here.
├── adapter/out/<name>/      one package per integration, implementing a port/out interface
└── config/                  Spring wiring (@Configuration). Only place that knows everything.
```
Each layer's `package-info.java` says what belongs there. Empty layers are fine; a rule applies as
soon as the first class lands in its layer.

## Rules
- Amounts are `BigDecimal`-based value objects with explicit scale and rounding. Never `double`/`float`.
- Business-rule violations throw a `DomainException` subclass (`NotFoundException` → 404, others → 422).
  Exception messages reach clients and logs: never put raw identifiers, amounts or PII in them.
- Validate input at the web boundary (Bean Validation) or with a `DomainException`; a bare
  `IllegalArgumentException` is treated as a bug (500).
- New external integration = new port in `port/out` + adapter in `adapter/out/<name>`. Never call an
  external system from `application` or `domain`.
- Anything that changes state on retry (payments, orders, messages) takes a client-supplied idempotency key. Once callers are authenticated, the key is unique per
  (caller, key): another caller's same key is a separate request, never a replay of someone else's response.
- Never log tokens, secrets, or personal data, and nothing the Domain rules below protect.
- Tests first. Every use case has a unit test with in-memory fakes; no Spring context in unit tests.
  `ApplicationContextTest` boots the full context to catch wiring mistakes.

## Domain rules
The checks this product's domain needs. The agents apply each line as one of their own (claude-factory ADR 0041):
a plan that breaks one is blocked, a change that breaks one is a MUST FIX. Start from a profile in the
java-pipeline plugin's `profiles/` (for example `banking.md`) or write the product's own.
- (none yet)

## Workflow
1. Start features with `/java-pipeline:new-feature`. Every feature starts from a spec in `docs/specs/` (copy `_template.md`). No spec → draft one with `/java-pipeline:intake <idea>` and get it approved.
2. Plan before coding; get the plan reviewed by the `java-pipeline:architect-reviewer` agent.
3. Work is done only when `./mvnw verify` passes — the plugin's Stop hook enforces this.
4. Significant design decisions → an ADR in `docs/adr/` (use `/java-pipeline:write-adr`).

## Don't
- Don't edit `ArchitectureTest` or `archunit.properties` to make a build pass. If a rule is wrong, stop and say so.
- Don't add dependencies without stating why in the plan.
- Don't lower `factory.coverage.*.minimum`, exclude classes from JaCoCo, skip Enforcer/JaCoCo
  (`-Denforcer.skip`, `-Djacoco.skip`) or exclude a banned dependency from the rule to get green: add tests or
  remove the dependency. The floor (80% lines, 70% branches) comes from factory-parent.
- Don't read `.env` or anything under `secrets/`.
- Stage files by path when committing; never `git add -A` / `git add .` (sandbox placeholders under `.claude/` break it).

## Persistence (Postgres)
- Data access: `JdbcClient` with explicit SQL in `adapter/out/persistence/`; map rows to domain records there. No JPA.
- Schema: Flyway migrations in `src/main/resources/db/migration/` (`V<n>__<description>.sql`). Never edit a
  merged migration; add a new one.
- Rollout: during a rolling update the previous version runs against the new schema. Prefer expand/contract
  (add → migrate → stop using → drop in a later release). A migration with a drop, rename, type change,
  `SET NOT NULL`, NOT NULL column without default, or new constraint/unique index must start with
  `-- rollout: compatible — <why>` or `-- rollout: recreate — <why>` (`MigrationRolloutTest` fails otherwise).
  `recreate` means downtime: the promotion that crosses it must add `deploy/k8s/components/recreate` to the
  overlay (`.github/scripts/check-deploy.sh` enforces it). Ask the user before choosing `recreate`.
- Amounts: `numeric(p, s)` columns ↔ `BigDecimal`. Never `real` / `double precision` for money.
- Read stored amounts without rounding (`setScale(currencyScale, RoundingMode.UNNECESSARY)`, error if it
  doesn't fit); reject request amounts with more decimals than the currency allows (400), never round them.
- Transactions: one per use-case call. Wrap the use-case bean in `config/` with
  `TransactionalUseCases.wrap(Port.class, new SomeService(...), transactionManager)`. No `@Transactional` in `application/`.
- Concurrency tests force the overlap with `support/DbLocks` (test-held lock + `awaitLockWaiters` scoped to
  the statement), never timing; assert deadlock-freedom as "no SQLState 40P01".
- Repository tests: `@PostgresTest` (real embedded Postgres + Flyway, rolled back per test); construct the adapter
  with the injected `JdbcClient`. Every `@SpringBootTest` also runs against the embedded database.
- Local run: `docker compose up -d` (you, outside the sandbox), then `./mvnw spring-boot:run`.

## Security (OAuth2 resource server)
- Every request needs a valid JWT except `/actuator/health/**` and `/actuator/prometheus` (management port only). Checked: signature (issuer's keys), issuer
  (`AUTH_ISSUER_URI`), audience (`AUTH_AUDIENCE`, default and always equal to `PUBLIC_MCP_URL`), expiry, and a usable `sub` (present,
  not blank, ≤ 255 chars, no control characters). No issuer, a blank issuer, an issuer not on https (plain http
  only to localhost / 127.x / [::1]) or a blank audience → no start. Calls to the issuer are https-only too. Calls to the issuer time out after 3s (request refused with 401).
- Scopes: `post-studio:read` for GET and HEAD, `post-studio:write` for everything else (`config/SecurityConfig`). Refine per
  endpoint there; never make an endpoint public without a spec saying so.
- Per-account rules ("only your own account") are business rules: pass the caller's subject (`jwt.getSubject()`)
  from the controller into the command and enforce it in the use case, before any other rule (someone else's
  data answers like not-found). Test each operation with a second caller.
- Idempotency keys are unique per (caller subject, key): the same key from another caller is a separate
  request, never a replay of the first caller's response. Test two callers with the same key.
- Tests: endpoint tests in a Spring context send `TestTokens.withScopes("post-studio:read")` as the Authorization
  header (real signed tokens from a local stand-in issuer, `support/TestJwtInitializer`). Cover 401 and 403 for new endpoints.
- Never log tokens, Authorization headers or full claims.
- Kubernetes: pass `AUTH_*` (and any Secret value) as explicit `env` keys, never `envFrom`: a stray key such as
  `SPRING_SECURITY_OAUTH2_RESOURCESERVER_JWT_AUDIENCES=` would silently weaken token checks.
