package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Test

class AutofillAssistToolTest {
    @Test
    fun handoffSchemaDoesNotRequestSensitivePageContext() {
        val parameters = AutofillAssistTool.getToolDefinitions().single().parameters
        assertFalse(parameters.any { it.name == "reason" || it.name == "url" })
    }
}
