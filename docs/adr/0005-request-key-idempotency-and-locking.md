# 0005. Idempotency keys for create_post and schedule_post: claim protocol, isolation, lock order

- Status: Accepted
- Date: 2026-12-30
- Deciders: Noel Abi Abdallah (spec 0001, criteria 10 to 13 and 22); implemented by the factory run for issue #3

## Context
A chat client may repeat a tool call. `create_post` and `schedule_post` take a client-supplied `requestId`; the
same caller sending the same request again must change nothing, the same id with different input is refused, and
another caller's identical id is a separate request. Two identical calls may arrive at the same moment, possibly on
two instances.

## Decision
- Table `post_requests`, primary key `(owner, request_id)` (the key is per caller subject), with the operation, a
  fingerprint of the input and the post it answered with. No foreign key: the key is written before the post.
- Fingerprint: SHA-256 over length-prefixed UTF-8 fields (`<length>:<value>`), starting with the operation, so no
  field value can shift into its neighbour. Schedule uses the UTC instant, so equal instants with different offsets
  are the same request.
- Isolation: READ COMMITTED (the default), one transaction per use-case call (`TransactionalUseCases`).
- Claim protocol (`PostRepository.recordRequest`): `INSERT ... ON CONFLICT (owner, request_id) DO NOTHING`; when no
  row was inserted, a separate `SELECT` statement reads the existing row. Two statements, because under READ COMMITTED
  the second sees the winner's commit, while one CTE or one statement would use a single snapshot and miss it. The
  loser's insert blocks on the winner's unique-index entry until the winner ends: if the winner commits, the loser
  replays; if it rolls back, the loser's insert succeeds and it continues as the first request.
- `create_post` order: validate input, look the key up, claim it, insert the post. Invalid input records nothing.
- `schedule_post` order: lock the post row (`select ... for update`, scoped by owner; someone else's post is
  "not found" before any other rule), look the key up (a replay returns the post's current state, even after
  `publishAt` has passed, and a different input is `REQUEST_ID_REUSED`), validate the date, claim the key, update.
  Lock order is always post row, then request row, so there is no deadlock; two different request ids on one post are
  serialized and the last one wins.
- Replays return the post's current state, not a snapshot of the first answer (intended: a later reschedule is visible
  to a repeated older request).

## Alternatives considered
- SERIALIZABLE isolation with retries: more failures to explain to a chat client, no gain over a unique key.
- Advisory locks per key: the unique index already serializes.
- Storing the first response: more data (post text twice) for no benefit.

## Consequences
- Positive: correct under concurrency without timing assumptions; tests force the overlap with `DbLocks`.
- Negative: request rows grow without bound; cleanup is a later spec (demo data may be wiped at any time).
