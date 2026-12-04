package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeCommandTest {
    @Test fun explicitShortContinuationAllowsPunctuationAndNaturalVariants() {
        listOf("كمل", "كمّل يالا!", "كمل شغل بقي", "كملي كده؟", "continue.", "resume").forEach {
            assertTrue(it, ResumeCommand.matches(it))
        }
    }

    @Test fun attachedChangesNegationAndToolMentionsAreNotBareResume() {
        listOf("كمل بس امسح المجلد", "متكملش", "كمل @tool:headless_browser",
            "continue in another workspace", "كمل\nافتح مستقل", "يا ريت تكمل").forEach {
            assertFalse(it, ResumeCommand.matches(it))
        }
    }
}
