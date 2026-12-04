# Autopilot event state implementation plan

**Goal:** Define transitions that the future transactional event inbox can use to prevent stale execution and unsafe replay.

**Design:** An inbox row contains only an opaque event ID, a rule revision, and a phase. Accept no message payload or tool data. A live revision is required before an event is claimed or dispatched. Claim and dispatch are separate, so restart can retry a claim that never entered dispatch but must hold an uncertain dispatch. This is a pure reducer, not a storage adapter or live background worker.

- Add specs for stale revision, duplicate claim, cancellation and restart boundaries.
- Run the Kotlin checks red, implement the reducer, then rerun.
- Publish as a separate draft on current main. SQLite/Room compare-and-set wiring, resource-level locks, and Android tests are follow-ups.
