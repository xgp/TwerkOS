# Events and webhooks

Every change in an environment (a user, an organization, a membership, a sign-in, a directory
update) makes an event with WorkOS's name and JSON. Your app reads events in order with the Events
API, or has them pushed to a webhook endpoint, signed as WorkOS signs them. Both use the WorkOS SDK
calls your app already makes. The event names TwerkOS sends are listed in
[supported-operations.md](supported-operations.md#events-and-webhooks); the ones it accepts and
never sends are in [not-implemented.md](not-implemented.md).

[![Events and webhooks: a webhook endpoint and its deliveries in the admin UI](images/events-and-webhooks-video.png)](https://youtu.be/MtiZo2_FdKc)

*A narrated tour: the Events page, a webhook endpoint verified with the SDK, failed deliveries retried until delivered, a test event, and the Events API, two and a half minutes. [Watch on YouTube](https://youtu.be/MtiZo2_FdKc).*

![The Events page in the admin UI: the environment's events, and one opened to its JSON](images/events-and-webhooks-events.png)

## Events

An event has an `event_…` ID, a name such as `organization_membership.created`, the object it is
about in `data` (with the same fields as the API's object), and `created_at`. Events are kept 30
days.

**Events** in the admin UI lists them newest first, filtered by type and time, and opens each to its
JSON. It exports CSV and JSON lines.

## The Events API

`events.listEvents` lists events of the types you name, oldest first, from a cursor your app keeps:

```js
const { data, listMetadata } = await workos.events.listEvents({
  events: ['user.created', 'organization_membership.created', 'dsync.user.updated'],
  after: lastEventId,
});
```

It also takes `range_start`, `range_end`, `organization_id` and `limit`. Pulling suits a sync job
that must see every event once, in order, after downtime.

## Webhooks

**Webhooks → Create endpoint** takes the endpoint URL and the events to send to it, grouped by
object. An endpoint must be HTTPS, as on WorkOS; the environment setting `webhooks.allow-http`
allows plain HTTP for a receiver on a development machine ([extension's README](../extension/README.md)).
From the API: `webhooks.createWebhookEndpoint`, `updateWebhookEndpoint`, `listWebhookEndpoints`,
`deleteWebhookEndpoint`.

![Creating an endpoint: its URL and the events it receives](images/events-and-webhooks-create-endpoint.png)

Each endpoint has its own signing secret, shown masked on its page; **Reveal** shows it and is
recorded in the Activity Log. Every request carries a `WorkOS-Signature` header (`t=<ms>, v1=<HMAC>`)
with the same format as WorkOS's, so your handler verifies it with the SDK, unchanged:

```js
const event = await workos.webhooks.constructEvent({
  payload: req.body,
  sigHeader: req.headers['workos-signature'],
  secret: process.env.WORKOS_WEBHOOK_SECRET,
});
```

## Deliveries and retries

An endpoint's page lists its deliveries: the event, the state, the HTTP status, and for each the
request body, the response body and the attempt. A delivery that fails (an error status, a timeout,
or no answer) is retried after 5 s, 30 s, 2 min, 10 min, 1 h and 4 h, then every 12 h, 12 attempts
in all; the environment setting `webhooks.retry-seconds` changes the schedule (D-43). Delivery is at
least once, so a handler should ignore an event ID it has seen.

![An endpoint's page: a delivery delivered on its fourth attempt, with the request and response](images/events-and-webhooks-delivery.png)

**Resend Event** sends a delivery again. **Send Test Event** sends a sample of any event the endpoint
receives, with new IDs and marked as a test; the deliveries list has a Live and a Test view.
**Actions** disables an endpoint (it receives nothing while disabled), enables it again, or deletes
it.

## Migrating from WorkOS

A migration imports webhook endpoints with their IDs and signing secrets, disabled until the
cutover enables them, so a receiver keeps its URL and secret. The Events API's cursors start again
on TwerkOS: a sync job resets its cursor at the cutover ([migrating-from-workos.md](migrating-from-workos.md)).

## What differs from WorkOS

- Some event names are accepted and never sent, and the failure events of SSO, OAuth, passkey, MFA
  and email verification are not sent ([not-implemented.md](not-implemented.md)).
- `dsync.token.*` are on the Events API only, as on WorkOS.
- The admin UI's other differences are in [admin-ui-differences.md](admin-ui-differences.md).
- Under the hood events come from Keycloak's event listener and the extension's own writes, stored
  in the extension's tables, and webhooks go through an outbox that several Keycloak nodes share
  without sending a delivery twice.
