package com.omnidev.workspace.ui.chat

import android.content.Context
import android.content.res.Configuration
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.omnidev.workspace.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import org.junit.runner.RunWith
import java.util.Locale

/**
 * The recovery card is read in the language of the conversation. Every label must exist in Arabic,
 * and the counters must substitute their arguments without turning the digits Arabic-Indic, because
 * the same card shows ids and tool names beside them.
 */
@RunWith(AndroidJUnit4::class)
class TaskRecoveryCopyTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val english = context.resources
    private val arabic = context.createConfigurationContext(
        Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag("ar-EG")) }
    ).resources

    private val labels = listOf(
        R.string.recovery_title,
        R.string.recovery_loading,
        R.string.recovery_dismiss,
        R.string.recovery_objective,
        R.string.recovery_steps,
        R.string.recovery_counts,
        R.string.recovery_last_activity,
        R.string.recovery_reconcile_required,
        R.string.recovery_review_hide,
        R.string.recovery_review_show,
        R.string.recovery_resume,
        R.string.recovery_resume_draft,
        R.string.recovery_resume_unavailable,
        R.string.recovery_cancel,
        R.string.recovery_active_step,
        R.string.recovery_completed_steps,
        R.string.recovery_no_completed,
        R.string.recovery_remaining_steps,
        R.string.recovery_no_open,
        R.string.recovery_unresolved_ops,
        R.string.recovery_invocation,
        R.string.recovery_target,
        R.string.recovery_reconcile_op,
        R.string.recovery_latest_cycle,
        R.string.recovery_none,
        R.string.recovery_cancel_title,
        R.string.recovery_cancel_body,
        R.string.recovery_cancel_yes,
        R.string.recovery_cancel_keep,
        R.string.recovery_dialog_title,
        R.string.recovery_dialog_task,
        R.string.recovery_dialog_op,
        R.string.recovery_dialog_choose,
        R.string.recovery_dialog_statement,
        R.string.recovery_dialog_placeholder,
        R.string.recovery_dialog_support,
        R.string.recovery_dialog_record,
        R.string.recovery_dialog_cancel,
        R.string.recovery_status_created,
        R.string.recovery_status_running,
        R.string.recovery_status_interrupted,
        R.string.recovery_status_awaiting_approval,
        R.string.recovery_status_blocked,
        R.string.recovery_status_incomplete,
        R.string.recovery_status_completed,
        R.string.recovery_status_failed,
        R.string.recovery_status_cancelled,
        R.string.recovery_invocation_pending,
        R.string.recovery_invocation_running,
        R.string.recovery_invocation_succeeded,
        R.string.recovery_invocation_failed,
        R.string.recovery_invocation_cancelled,
        R.string.recovery_invocation_interrupted,
        R.string.recovery_invocation_unknown
    )

    @Test
    fun everyRecoveryLabelHasArabicCopy() {
        labels.forEach { id ->
            val name = english.getResourceEntryName(id)
            assertNotEquals("no Arabic copy for $name", english.getString(id), arabic.getString(id))
        }
    }

    @Test
    fun countersReadInArabicWithLatinDigits() {
        assertEquals(
            "الخطوات اللي خلصت: 1 من 3 · نسخة الخطة 2",
            arabic.getString(R.string.recovery_steps, "1", "3", "2")
        )
        assertEquals(
            "دورات 4 · نجح 5 · فشل 2 · لسه محلول 1",
            arabic.getString(R.string.recovery_counts, "4", "5", "2", "1")
        )
        assertEquals("patch_file_content · مش معروفة", arabic.getString(
            R.string.recovery_tool_status, "patch_file_content",
            arabic.getString(R.string.recovery_invocation_unknown)
        ))
    }
}
