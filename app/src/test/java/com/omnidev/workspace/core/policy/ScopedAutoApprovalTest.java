package com.omnidev.workspace.core.policy;

import org.junit.Test;
import static org.junit.Assert.*;
import static com.omnidev.workspace.core.policy.ScopedAutoApproval.Operation.*;

public class ScopedAutoApprovalTest {
    private long time = 1000;
    private final ScopedAutoApproval rules = new ScopedAutoApproval(() -> time);
    private final String hash = "1111111111111111111111111111111111111111111111111111111111111111";
    private ScopedAutoApproval.Target target(ScopedAutoApproval.Operation op, String account, String id) {
        return new ScopedAutoApproval.Target(op, account, id, hash);
    }

    @Test public void requiresNativeReviewAndExactMatch() {
        ScopedAutoApproval.Target rename = target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "fileA");
        assertNull(rules.issueFromReviewedNativeUi(rename, 1000, 1, ignored -> true));
        rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
        assertNull(rules.issueFromReviewedNativeUi(rename, 1000, 1, ignored -> false));
        assertNotNull(rules.issueFromReviewedNativeUi(rename, 1000, 1, ignored -> true));
        assertFalse(rules.consume(target(DRIVE_RENAME_PRIVATE_FILE, "y@example.org", "fileA"), true, true, true));
        assertFalse(rules.consume(target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "fileB"), true, true, true));
        assertFalse(rules.consume(new ScopedAutoApproval.Target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "fileA", hash.replace('1','2')), true, true, true));
        assertFalse(rules.consume(rename, false, true, true));
        assertFalse(rules.consume(rename, true, false, true));
        assertFalse(rules.consume(rename, true, true, false));
        assertTrue(rules.consume(rename, true, true, true));
        assertFalse(rules.consume(rename, true, true, true));
    }

    @Test public void trashIsSeparatelyOffAndRevocable() {
        ScopedAutoApproval.Target trash = target(DRIVE_TRASH_PRIVATE_FILE, "u@example.org", "fileA");
        rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
        assertNull(rules.issueFromReviewedNativeUi(trash, 1000, 1, ignored -> true));
        rules.setFromNativeUi(DRIVE_TRASH_PRIVATE_FILE, true);
        String grant = rules.issueFromReviewedNativeUi(trash, 1000, 1, ignored -> true);
        assertNotNull(grant);
        assertTrue(rules.revokeFromNativeUi(grant));
        assertFalse(rules.consume(trash, true, true, true));
        assertNotNull(rules.issueFromReviewedNativeUi(trash, 1000, 1, ignored -> true));
        rules.setFromNativeUi(DRIVE_TRASH_PRIVATE_FILE, false);
        rules.setFromNativeUi(DRIVE_TRASH_PRIVATE_FILE, true);
        assertFalse(rules.consume(trash, true, true, true));
    }

    @Test public void expirationAndAuditAreBoundedAndContentFree() {
        ScopedAutoApproval.Target rename = target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "fileA");
        rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
        assertNull(rules.issueFromReviewedNativeUi(rename, Long.MAX_VALUE, 1, ignored -> true));
        assertNull(rules.issueFromReviewedNativeUi(rename, 100, Integer.MAX_VALUE, ignored -> true));
        assertNotNull(rules.issueFromReviewedNativeUi(rename, 100, 1, ignored -> true));
        time += 100;
        assertFalse(rules.consume(rename, true, true, true));
        for (int i = 0; i < 70; i++) {
            assertNotNull(rules.issueFromReviewedNativeUi(rename, 100, 1, ignored -> true));
            assertTrue(rules.consume(rename, true, true, true));
        }
        assertEquals(64, rules.audit().size());
        assertFalse(rules.audit().toString().contains("u@example.org"));
        assertFalse(rules.audit().toString().contains("fileA"));
        assertFalse(rules.audit().toString().contains(hash));
    }

    @Test public void disablingDuringNativeReviewDoesNotResurrectTheRule() {
        ScopedAutoApproval.Target rename = target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "fileA");
        rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
        assertNull(rules.issueFromReviewedNativeUi(rename, 1000, 1, ignored -> {
            rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, false);
            rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
            return true;
        }));
    }

    @Test public void concurrentDispatchConsumesOnlyOnce() throws Exception {
        ScopedAutoApproval.Target trash = target(DRIVE_TRASH_PRIVATE_FILE, "u@example.org", "fileA");
        rules.setFromNativeUi(DRIVE_TRASH_PRIVATE_FILE, true);
        assertNull(rules.issueFromReviewedNativeUi(trash, 1000, 2, ignored -> true));
        assertNotNull(rules.issueFromReviewedNativeUi(trash, 1000, 1, ignored -> true));
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            java.util.concurrent.Callable<Boolean> attempt = () -> {
                start.await();
                return rules.consume(trash, true, true, true);
            };
            java.util.concurrent.Future<Boolean> left = executor.submit(attempt);
            java.util.concurrent.Future<Boolean> right = executor.submit(attempt);
            start.countDown();
            assertTrue(left.get() != right.get());
        } finally { executor.shutdownNow(); }
    }

    @Test public void nativeReviewCannotBeReplayedOrHandedToAnotherStore() {
        ScopedAutoApproval.Target rename = target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "fileA");
        rules.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
        ScopedAutoApproval.PendingNativeReview review = rules.beginNativeReview(rename, 1000, 1);
        assertNotNull(review);
        ScopedAutoApproval other = new ScopedAutoApproval(() -> time);
        other.setFromNativeUi(DRIVE_RENAME_PRIVATE_FILE, true);
        assertNull(other.finishNativeReview(review, true));
        assertNull(rules.finishNativeReview(review, false));
        assertNull(rules.finishNativeReview(review, true));
        review = rules.beginNativeReview(rename, 1000, 1);
        time += 60_000;
        assertNull(rules.finishNativeReview(review, true));
    }

    @Test(expected = IllegalArgumentException.class) public void wildcardResourceRejected() {
        target(DRIVE_RENAME_PRIVATE_FILE, "u@example.org", "*");
    }
}
