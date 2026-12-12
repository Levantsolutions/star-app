# Platform contract versions supported

The mobile team reads the platform's mobile changelog before each release and records here which
contract versions this app supports (docs/PROMPT.md 9.4).

| App version | Contract versions | Read from the platform | Notes |
|---|---|---|---|
| 0.1.0 (in development) | 1 | Contract v1 at platform main `d01bba0` (steps 1.1 to 1.7); demo data at platform main `c6d4e99` | Contract v1 sign-in, second step and sign-out, profile, notifications and device registration. Built for the capability answer, the app-version header with its update screen, and the signed app config, which switch on when the platform ships them. The routes of steps 1.1 to 1.7 join as each wiring PR in docs/HANDOFF.md lands |

When the platform moves to a contract version the app does not support, the app pauses only the
affected features, and asks for an update when the platform raises the minimum app version.
