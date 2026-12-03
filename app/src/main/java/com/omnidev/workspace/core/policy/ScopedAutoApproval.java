package com.omnidev.workspace.core.policy;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Additive, process-local rules for explicitly reviewed actions only.
 * This must never wrap generic ConfirmationGate requests, process raw tool args, or enable a capability.
 * Expiry is monotonic, and rules/toggles are discarded by Android process death.
 */
public final class ScopedAutoApproval {
    public enum Operation {
        DRIVE_RENAME_PRIVATE_FILE("google_drive", 3),
        DRIVE_TRASH_PRIVATE_FILE("google_drive", 1);

        public final String service;
        private final int maxUses;

        Operation(String service, int maxUses) { this.service = service; this.maxUses = maxUses; }
    }
    public interface Clock { long elapsedRealtime(); }
    public interface NativeReview { boolean approved(Target target); }
    public enum AuditEvent { CREATED, CONSUMED, REVOKED, EXPIRED }

    public static final class Target {
        public final Operation operation;
        public final String account;
        public final String resource;
        private final String payloadSha256;

        public Target(Operation operation, String account, String resource, String payloadSha256) {
            if (operation == null || account == null || account.length() > 254
                    || !account.matches("[A-Za-z0-9_+%-]+(?:\\.[A-Za-z0-9_+%-]+)*@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+")
                    || resource == null || !resource.matches("[A-Za-z0-9_-]{1,128}")
                    || payloadSha256 == null || !payloadSha256.matches("[a-f0-9]{64}")) {
                throw new IllegalArgumentException("Invalid scoped approval target.");
            }
            this.operation = operation;
            this.account = account.toLowerCase(Locale.ROOT);
            this.resource = resource;
            this.payloadSha256 = payloadSha256;
        }

        private boolean matches(Target candidate) {
            return candidate != null && operation == candidate.operation && account.equals(candidate.account)
                && resource.equals(candidate.resource) && payloadSha256.equals(candidate.payloadSha256);
        }
    }

    private static final long MAX_TTL_MS = 15L * 60_000;
    private static final long MAX_REVIEW_MS = 60_000;
    private static final int MAX_RULES = 16;
    private static final int MAX_AUDIT = 64;
    private final Clock clock;
    private final EnumMap<Operation, Boolean> enabled = new EnumMap<>(Operation.class);
    private final EnumMap<Operation, Long> generations = new EnumMap<>(Operation.class);
    private final LinkedHashMap<String, Rule> rules = new LinkedHashMap<>();
    private final ArrayDeque<AuditEntry> history = new ArrayDeque<>();

    public ScopedAutoApproval(Clock clock) {
        if (clock == null) throw new IllegalArgumentException("Monotonic clock required.");
        this.clock = clock;
        for (Operation operation : Operation.values()) {
            generations.put(operation, 0L);
            enabled.put(operation, false);
        }
    }

    public synchronized boolean isEnabled(Operation operation) {
        return Boolean.TRUE.equals(enabled.get(operation));
    }

    /** Local settings only. A switch never creates a rule. Turning it off revokes its old rules. */
    public synchronized void setFromNativeUi(Operation operation, boolean allow) {
        if (operation == null || isEnabled(operation) == allow) return;
        enabled.put(operation, allow);
        generations.put(operation, generations.get(operation) + 1);
        if (!allow) {
            Iterator<Rule> iterator = rules.values().iterator();
            while (iterator.hasNext()) {
                Rule rule = iterator.next();
                if (rule.target.operation == operation) {
                    iterator.remove();
                    record(AuditEvent.REVOKED, rule.id, rule.target.operation, clock.elapsedRealtime());
                }
            }
        }
    }

    /**
     * Native owner UI only. Start before opening the local authenticated review; display the
     * prepared account, exact resource, operation and payload. Do not persist this ticket.
     */
    public synchronized PendingNativeReview beginNativeReview(Target target, long ttlMs, int maxUses) {
        if (target == null || ttlMs <= 0 || ttlMs > MAX_TTL_MS || maxUses <= 0
                || maxUses > target.operation.maxUses || !isEnabled(target.operation)) return null;
        long started = clock.elapsedRealtime();
        if (started < 0) return null;
        return new PendingNativeReview(this, target, ttlMs, maxUses, started, generations.get(target.operation));
    }

    /** Call only after the bound native prompt returns. No model or generic gate may mint a rule. */
    public synchronized String finishNativeReview(PendingNativeReview review, boolean locallyAuthenticatedApproval) {
        if (review == null || review.owner != this || review.used) return null;
        review.used = true;
        if (!locallyAuthenticatedApproval) return null;
        long now = clock.elapsedRealtime();
        Target target = review.target;
        if (now < review.started || now - review.started >= MAX_REVIEW_MS || now > Long.MAX_VALUE - review.ttlMs
                || !isEnabled(target.operation) || review.generation != generations.get(target.operation)) return null;
        prune(now);
        if (rules.size() >= MAX_RULES) return null;
        for (Rule existing : rules.values()) if (existing.target.matches(target)) return null;
        String id = UUID.randomUUID().toString();
        rules.put(id, new Rule(id, target, now, now + review.ttlMs, review.maxUses));
        record(AuditEvent.CREATED, id, target.operation, now);
        return id;
    }

    /** Convenience for an already-threaded native review callback. Use the ticket for Compose. */
    public String issueFromReviewedNativeUi(Target target, long ttlMs, int maxUses, NativeReview review) {
        if (review == null) return null;
        PendingNativeReview pending = beginNativeReview(target, ttlMs, maxUses);
        return pending == null ? null : finishNativeReview(pending, review.approved(target));
    }

    public static final class PendingNativeReview {
        private final ScopedAutoApproval owner;
        private final Target target;
        private final long ttlMs;
        private final int maxUses;
        private final long started;
        private final long generation;
        private boolean used;
        private PendingNativeReview(ScopedAutoApproval owner, Target target, long ttlMs, int maxUses,
                                    long started, long generation) {
            this.owner = owner; this.target = target; this.ttlMs = ttlMs; this.maxUses = maxUses;
            this.started = started; this.generation = generation;
        }
    }

    /**
     * The typed adapter must verify these facts, not accept them from the model: current connected
     * account and OAuth permission, privately owned/non-shared non-folder file, and safe target/
     * payload unchanged since review. For trash, verify recoverability on the private Drive.
     * Call once immediately before admission; consuming starts one attempt, not proof of success.
     * Any false result follows normal interactive approval. Never reuse after a timeout/error.
     */
    public synchronized boolean consume(Target target, boolean currentAccessVerified,
                                        boolean privateOwnershipVerified, boolean safeUnchangedTargetVerified) {
        if (target == null || !currentAccessVerified || !privateOwnershipVerified || !safeUnchangedTargetVerified
                || !isEnabled(target.operation)) return false;
        long now = clock.elapsedRealtime();
        prune(now);
        Iterator<Rule> iterator = rules.values().iterator();
        while (iterator.hasNext()) {
            Rule rule = iterator.next();
            if (!rule.target.matches(target)) continue;
            if (--rule.remaining == 0) iterator.remove();
            record(AuditEvent.CONSUMED, rule.id, rule.target.operation, now);
            return true;
        }
        return false;
    }

    public synchronized boolean revokeFromNativeUi(String id) {
        Rule rule = rules.remove(id);
        if (rule == null) return false;
        record(AuditEvent.REVOKED, id, rule.target.operation, clock.elapsedRealtime());
        return true;
    }

    /** Native settings only; never return this to the agent or send it to telemetry. */
    public synchronized List<RuleView> viewForNativeUi() {
        long now = clock.elapsedRealtime();
        prune(now);
        List<RuleView> result = new ArrayList<>();
        for (Rule rule : rules.values()) result.add(new RuleView(rule, now));
        return result;
    }

    public synchronized List<AuditEntry> audit() {
        return new ArrayList<>(history);
    }

    private void prune(long now) {
        Iterator<Rule> iterator = rules.values().iterator();
        while (iterator.hasNext()) {
            Rule rule = iterator.next();
            if (now < rule.created || now >= rule.expires) {
                iterator.remove();
                record(AuditEvent.EXPIRED, rule.id, rule.target.operation, now);
            }
        }
    }

    private void record(AuditEvent event, String id, Operation operation, long now) {
        if (history.size() == MAX_AUDIT) history.removeFirst();
        history.addLast(new AuditEntry(event, id, operation, now));
    }

    /** Redacted: no account, resource identifier, payload hash, content or API output. */
    public static final class AuditEntry {
        public final AuditEvent event;
        public final String ruleId;
        public final Operation operation;
        public final long elapsedRealtime;
        private AuditEntry(AuditEvent event, String ruleId, Operation operation, long elapsedRealtime) {
            this.event = event; this.ruleId = ruleId; this.operation = operation; this.elapsedRealtime = elapsedRealtime;
        }
    }

    public static final class RuleView {
        public final String id;
        public final Operation operation;
        public final String account;
        public final String resource;
        public final int remaining;
        public final long expiresInMillis;
        private RuleView(Rule rule, long now) {
            id = rule.id; operation = rule.target.operation; account = rule.target.account;
            resource = rule.target.resource; remaining = rule.remaining; expiresInMillis = rule.expires - now;
        }
    }

    private static final class Rule {
        final String id;
        final Target target;
        final long created;
        final long expires;
        int remaining;
        Rule(String id, Target target, long created, long expires, int remaining) {
            this.id = id; this.target = target; this.created = created; this.expires = expires; this.remaining = remaining;
        }
    }
}
