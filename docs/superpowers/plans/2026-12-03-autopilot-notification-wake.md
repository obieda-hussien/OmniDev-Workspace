# Autopilot notification wake Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax.

**Goal:** Let the owner watch one verified conversation and see repeatable, local-only wake outcomes.
**Architecture:** The Android listener validates platform identity and feeds a pure policy. A private serialized store commits the watermark before notification; Settings shows status and controls the watch.
**Tech Stack:** Kotlin, Android 11 notification ranking, Compose, coroutines, AtomicFile.
**Spec:** docs/AUTOPILOT_EVENT_TASKS.md

## Global constraints

Android 11+ pilot; explicit opt-in; no message body persistence, outbound action or account connection.

## Review focus

Different chats with identical labels, broadcast/group/system summaries, listener reconnect, duplicate/late notifications, and stop while a match is pending.

## Tasks

- [ ] Write JVM regression tests for exact identity, replay, out-of-order, time bounds and budget overflow; observe red before adding policy.
- [ ] Implement `domain/autopilot/NotificationWatchPolicy.kt` and run the policy tests.
- [ ] Wire adapter only on the system's live callback, skip non-personal and pre-unlock events, and verify write-before-notify under the same serialized rule lifecycle.
- [ ] Add the explicit discovery/start/stop UI in Scheduled Tasks. No category or group is assumed supported unless Android provides the required identity.
- [ ] Run scoped tests, Android CI and a real X689 device test when available. Keep unavailable verification explicit.
