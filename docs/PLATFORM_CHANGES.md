# Platform contract versions supported

The mobile team reads the platform's mobile changelog before each release and records here which
contract versions this app supports (docs/PROMPT.md 9.4).

| App version | Contract versions | Notes |
|---|---|---|
| 0.1.0 (in development) | 1 | Routes: native sign-in, second step, sign-out; `/api/v1/mobile/me`, notifications, notifications/read, device PUT and DELETE. Notification item field names are provisional until checked against `openapi.yaml` |

When the platform moves to a contract version the app does not support, the app pauses only the
affected features, and asks for an update when the platform raises the minimum app version.
