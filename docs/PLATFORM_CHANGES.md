# Platform contract versions supported

The mobile team reads the platform's mobile changelog before each release and records here which
contract versions this app supports (docs/PROMPT.md 9.4).

| App version | Contract versions | Read from the platform | Notes |
|---|---|---|---|
| 0.1.0 (in development) | 1 | docs/mobile/API-CONTRACT.md and openapi.yaml at main `65fae05`; MOBILE-API-2 design at PR #770 head; demo dataset at PR #769 head | Routes: native sign-in, second step, sign-out; `/api/v1/mobile/me`, notifications, notifications/read, device PUT and DELETE. Built for step 1.1 (capabilities, `X-App-Version`, 426) and 1.1a (app config), which switch on when the platform ships them |

When the platform moves to a contract version the app does not support, the app pauses only the
affected features, and asks for an update when the platform raises the minimum app version.
