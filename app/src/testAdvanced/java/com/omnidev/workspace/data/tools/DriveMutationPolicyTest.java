package com.omnidev.workspace.data.tools;

import org.junit.Test;
import static org.junit.Assert.*;

public class DriveMutationPolicyTest {
    @Test public void separatesWriteTrashAndShare() {
        assertEquals("write", DriveMutationPolicy.grant("rename"));
        assertEquals("trash", DriveMutationPolicy.grant("trash"));
        assertEquals("restore", DriveMutationPolicy.grant("restore"));
        assertEquals("share", DriveMutationPolicy.grant("share"));
        assertNull(DriveMutationPolicy.grant("delete"));
        assertNull(DriveMutationPolicy.grant("share_public"));
    }

    @Test public void shareOnlyAcceptsNamedRecipientAndLimitedRole() {
        assertTrue(DriveMutationPolicy.share("reader", "reviewer@example.org"));
        assertTrue(DriveMutationPolicy.share("writer", "reviewer@example.org"));
        assertFalse(DriveMutationPolicy.share("owner", "reviewer@example.org"));
        assertFalse(DriveMutationPolicy.share("reader", "a@b.org,c@d.org"));
        assertFalse(DriveMutationPolicy.share("reader", "a@b.org\n"));
    }

    @Test public void titleCannotManipulateApprovalPreview() {
        assertTrue(DriveMutationPolicy.title("ملف تجريبي"));
        assertFalse(DriveMutationPolicy.title("file\nTo: someone"));
        assertFalse(DriveMutationPolicy.title("file\u202e"));
        assertFalse(DriveMutationPolicy.title(""));
    }
}
