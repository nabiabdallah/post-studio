# Spec: Credits with Stripe test mode

- Status: Approved
- Owner: Noel Abi Abdallah
- Related ADRs: those of spec 0001; one new ADR for the credit ledger

Build this only after spec 0001 is built, merged into `main` and checked on the laptop.

## Problem
A paid product behind a chat connector needs a way to charge for usage. The demo must show that credits are spent
once, never lost and never go below zero, even when a chat app repeats a call or Stripe repeats a notification.

## Scope
**In:**
- A credit balance per person, kept as a ledger of entries.
- 5 free credits for each new person.
- Scheduling a draft costs 1 credit. Everything else stays free.
- One new tool, `get_credits`.
- Buying a pack of 20 credits for USD 5.00 with Stripe Checkout in test mode, started over HTTP, outside the chat.

**Out (explicitly not doing):**
- Public hosting: like spec 0001, this runs on the owner's laptop only.
- Live payments. The service refuses to start with a live key.
- Buying inside the chat, or a tool that returns a payment link. OpenAI's plugin guidelines currently allow
  commerce for physical goods only; a plugin may explain that more credits are needed.
- The web page with the "Buy" button. It is a separate `web-pipeline` project that calls this API.
- Refunds, invoices, tax, subscriptions, other packs or currencies.

## Contract

### Tools
| Tool | Input | Output | Scope | Hints |
|---|---|---|---|---|
| `get_credits` | none | `{ balance: integer }` | `post-studio:read` | read-only |

`schedule_post` (spec 0001) changes in one way: moving a post from `DRAFT` to `SCHEDULED` costs 1 credit. With a
balance of 0 it returns the new error code `INSUFFICIENT_CREDITS`, with the message "You have no credits left."
Changing the date of a post that is already scheduled stays free.

### HTTP
`POST /credit-purchases`, token with `post-studio:write`, header `Idempotency-Key` (required, 1 to 100 characters),
no body.
Response 201: `{ "purchaseId": UUID, "checkoutUrl": string }`. Errors: RFC 9457 problem+json.

`POST /stripe/webhook`, no token; the `Stripe-Signature` header is required and checked against the raw body.
Handles `checkout.session.completed` and `checkout.session.async_payment_succeeded`. Any other event type: 200 and
ignored.

### Configuration
`STRIPE_API_KEY` (must be a test key), `STRIPE_WEBHOOK_SECRET`, `CHECKOUT_SUCCESS_URL`, `CHECKOUT_CANCEL_URL`.
Secrets are passed as explicit `env` keys.

## Authorization
- A person sees and spends only their own credits, identified by the token subject.
- The webhook is the only new public path. A valid Stripe signature is its authorization.
- The purchase stored by this service decides who gets the credits and how many. Neither is taken from the webhook.

## Acceptance criteria
**Balance**
1. Given a new person, when `get_credits` is called, then the balance is 5.
2. Given two first calls from one new person at the same moment, then the free credits are granted once.
3. Given two people, then neither one's calls ever change the other's balance.

**Spending**
4. Given a balance of at least 1, when a draft is scheduled, then the balance falls by 1 in the same transaction.
5. Given a balance of 0, when a draft is scheduled, then the result is `INSUFFICIENT_CREDITS` and the post stays
   `DRAFT`.
6. Given a balance of 1 and two different drafts scheduled at the same moment, then exactly one succeeds and the
   balance is 0.
7. Given a repeated `schedule_post` with the same `requestId`, then the original result is returned and no second
   credit is spent.
8. Given a post that is already scheduled, when its date changes, then no credit is spent.
9. Given scheduling fails for any reason, then no credit is spent.

**Buying**
10. Given a valid token, when `POST /credit-purchases` is called, then a pending purchase is stored and a Stripe
    Checkout URL for USD 5.00 is returned. The balance is unchanged.
11. Given the same caller and `Idempotency-Key`, then the same purchase and URL are returned and Stripe holds one
    session. Another caller's same key is a separate purchase.
12. Given a paid session and a valid signature, when the webhook arrives, then 20 credits are added once and the
    purchase is completed.
13. Given the same event again, or a second event for the same purchase, including at the same moment, then the
    answer is 200 and no more credits are added.
14. Given a completed session that isn't paid yet, then no credits are added until the payment succeeds.
15. Given a missing or wrong signature, or one older than 5 minutes, then the answer is 400 and nothing changes.
16. Given a signed event whose session is unknown, or whose amount or currency differs from the purchase, then no
    credits are added, the answer is 200 and an alertable log entry is written without personal data.
17. Given a missing or live `STRIPE_API_KEY`, or a missing webhook secret, then the service doesn't start.
18. Given any balance, then it equals the sum of that person's ledger entries, and ledger entries are never changed
    or deleted.

## Failure modes
- Stripe slow or unavailable during a purchase: 503 after at most 5 seconds. A retry with the same
  `Idempotency-Key` finishes the same purchase and never creates a second session.
- Database unavailable while a webhook arrives: 500, so Stripe sends it again. Criterion 13 makes that safe.
- The person closes the checkout page: the purchase stays pending and costs nothing.
- Missing token: 401. Missing scope: 403. Missing `Idempotency-Key`: 400.

## Rollout
Adds tables only, so the running version survives. People who already have posts get their 5 free credits on their
first call after the release. During the rolling update an old pod may schedule a post without charging: accepted,
because this is a demo.

On the laptop Stripe can't reach the webhook directly. The owner forwards test events with the Stripe CLI
(`stripe listen --forward-to localhost:8080/stripe/webhook`) and uses the signing secret it prints as
`STRIPE_WEBHOOK_SECRET`. The automated tests need neither the CLI nor a Stripe account.

## Non-functional
- Credits are whole numbers. Money is a `BigDecimal` value object with a currency.
- Stripe is reached only through a `port/out` interface with its adapter in `adapter/out/stripe`. Tests never call
  Stripe.
- Mutation-check: the balance lock, the single grant per purchase, the signature check and the ownership checks.
- Never logged: keys, signatures, checkout URLs, webhook bodies, subjects.

## Open questions
- none
