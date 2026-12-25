package com.omnidev.workspace.data.tools

import com.omnidev.workspace.domain.engine.LauncherExecutionLedger
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class LauncherExecutionLedgerTest {
    private fun args(action: String, dry: Boolean = false) = mapOf("action" to "execute_capability", "action_name" to action,
        "json_payload" to "{\"expectedRevision\":\"old\"}", "dry_run" to dry.toString())
    private fun outcome(data: JSONObject) = JSONObject().put("ok", true).put("result_json", JSONObject()
        .put("type", "com.omnilink.sdk.ActionOutcome.Success").put("data", data).toString()).toString()
    @Test fun inspectionAndPlanOnlyDoNotRequireMutations() {
        assertFalse(objectiveLedger("Inspect launcher capabilities").requiresAction)
        assertFalse(objectiveLedger("Organize launcher, plan only, do not execute").requiresAction)
    }
    @Test fun arabicFollowupRetainsOrganizationIntent() {
        assertTrue(objectiveLedger("رتب التطبيقات والمجلدات على الشاشة\nابدء يالا").requiresAction)
        assertFalse(objectiveLedger("رتب التطبيقات بس متنفذش").requiresAction)
    }
    /**
     * #552: the ledger used to be built from the last 2,400 characters of recent intent plus the
     * objective, so a Launcher sentence from an earlier turn could end an unrelated run on
     * "Launcher changes remain unverified". Only this turn's objective may ask for Launcher work.
     */
    @Test fun anEarlierLauncherTurnDoesNotMakeThisTurnALauncherTask() {
        val ledger = objectiveLedger(
            "إيه حالة الجو النهاردة؟",
            "رتب اللانشر و نزل التطبيقات في مجلدات"
        )
        assertFalse(ledger.requiresAction)
        assertFalse(ledger.needsActionGuidance)
        assertNull(ledger.completionFeedback())
        assertNull(ledger.checkTool("run_terminal", mapOf("command" to "ls")))
    }

    /**
     * The reviewer's three phrases: a folders request is arrangement work whether or not it names the
     * screen, and without this the guard stops firing and the run can end on prose without touching Home.
     */
    @Test fun aFoldersRequestKeepsItsGuardWithoutTheScreenWord() {
        for (objective in listOf("رتب التطبيقات والمجلدات", "نظم التطبيقات في مجلدات", "انقل التطبيقات في مجلدات")) {
            val ledger = objectiveLedger(objective)
            assertTrue(objective, ledger.requiresAction)
            assertTrue(objective, ledger.needsActionGuidance)
            assertNotNull(objective, ledger.checkTool("run_terminal", mapOf("command" to "ls")))
        }
    }

    @Test fun theGenericAppsWordAloneIsNotALauncherRequest() {
        assertFalse(objectiveLedger("رتب التطبيقات").requiresAction)
        assertTrue(objectiveLedger("رتب التطبيقات والمجلدات على الشاشة").requiresAction)
    }

    @Test fun anExplanatoryLauncherQuestionStaysAQuestion() {
        val ledger = objectiveLedger("إزاي أرتب اللانشر؟", "رتب اللانشر")
        assertFalse(ledger.requiresAction)
        assertNull(ledger.completionFeedback())
    }

    @Test fun aGenuineLauncherRequestWithNoMutationStillEndsOnTheLauncherReason() {
        val ledger = objectiveLedger("Arrange my home screen into folders")
        assertTrue(ledger.needsActionGuidance)
        repeat(3) { assertNotNull(ledger.completionFeedback()) }
        assertTrue(ledger.exhausted)
        assertTrue(ledger.failureMessage().startsWith("Launcher changes remain unverified"))
    }

    @Test fun readsAndShellFilesCannotCompleteOrganization() {
        val ledger = objectiveLedger("Organize launcher home screen")
        ledger.observe("omni_link", args("launcher.health"), outcome(JSONObject().put("ready", true)), false)
        ledger.observe("omni_link", args("launcher.get_layout"), outcome(JSONObject().put("revision", "old")), false)
        ledger.observe("run_terminal", emptyMap(), "exit=0", false)
        assertNotNull(ledger.completionFeedback())
        assertNotNull(ledger.checkTool("run_terminal", mapOf("command" to "mkdir Organizer")))
    }
    @Test fun dryRunsAndFailuresAreNotMutations() {
        val ledger = objectiveLedger("Organize launcher home screen")
        ledger.observe("omni_link", args("launcher.move_items", true), outcome(JSONObject()), false)
        assertNotNull(ledger.completionFeedback())
        ledger.observe("omni_link", args("launcher.move_items"), "{\"ok\":false,\"code\":\"stale_layout\"}", true)
        assertNotNull(ledger.completionFeedback())
    }
    @Test fun scheduledMutationNeedsFreshLayout() {
        val ledger = objectiveLedger("Organize launcher home screen")
        ledger.observe("omni_link", args("launcher.move_items"), outcome(JSONObject().put("reloadScheduled", true)), false)
        assertNotNull(ledger.completionFeedback())
        ledger.observe("omni_link", args("launcher.get_layout"), outcome(JSONObject().put("revision", "old")), false)
        assertNotNull(ledger.completionFeedback())
        ledger.observe("omni_link", args("launcher.get_layout"), outcome(JSONObject().put("revision", "new")), false)
        assertNull(ledger.completionFeedback())
    }
    @Test fun drawerFolderDoesNotSubstituteForHomeFolder() {
        val ledger = objectiveLedger("Create folders on launcher home screen")
        ledger.observe("omni_link", args("launcher.create_folder"), outcome(JSONObject().put("folderId", 5)), false)
        assertNotNull(ledger.completionFeedback())
    }
    @Test fun recoveryIsBoundedAndExplicitExportCanWrite() {
        val ledger = objectiveLedger("Organize launcher home screen")
        repeat(3) { assertNotNull(ledger.completionFeedback()) }
        assertTrue(ledger.exhausted)
        assertNull(objectiveLedger("Organize launcher and export a file").checkTool("run_terminal", emptyMap()))
    }
    @Test fun onlyExactReadCapabilitiesAreReadOnly() {
        assertTrue(OmniLinkActionSemantics.isReadOnly(args("launcher.get_layout")))
        assertTrue(OmniLinkActionSemantics.isReadOnly(mapOf("action" to "discover_capabilities")))
        assertFalse(OmniLinkActionSemantics.isReadOnly(args("launcher.create_home_folder")))
        assertFalse(OmniLinkActionSemantics.isReadOnly(args("launcher.unknown")))
    }

    @Test fun explanatoryAndProjectGoalsCanCompleteWithoutChangingHome() {
        for (goal in listOf("How do I organize my launcher?", "Create a launcher app project", "Implement launcher folder organization in the repository", "اشرح ازاي ارتب التطبيقات", "اعمل مشروع لانشر")) {
            val ledger = objectiveLedger(goal)
            assertFalse(goal, ledger.requiresAction)
            assertNull(ledger.checkTool("write_file", emptyMap()))
            assertNull(ledger.completionFeedback())
        }
        assertTrue(objectiveLedger("Can you organize my launcher?").requiresAction)
    }
    @Test fun explicitHomeFolderWordingRejectsDrawerSubstitution() {
        val ledger = objectiveLedger("Create home folders in my launcher")
        ledger.observe("omni_link", args("launcher.create_folder"), outcome(JSONObject().put("folderId", 5)), false)
        assertNotNull(ledger.completionFeedback())
        ledger.observe("omni_link", args("launcher.create_home_folder"), outcome(JSONObject().put("reloadScheduled", true)), false)
        ledger.observe("omni_link", args("launcher.get_layout"), outcome(JSONObject().put("revision", "new")), false)
        assertNull(ledger.completionFeedback())
    }
    @Test fun steeringPreservesCommittedHomeMutationAndRequiresReadback() {
        val original = objectiveLedger("Create home folders in my launcher")
        original.observe("omni_link", args("launcher.create_home_folder"), outcome(JSONObject().put("reloadScheduled", true)), false)
        val redirected = original.redirected("Create home folders in my launcher and keep the dock unchanged")
        assertTrue(redirected.completionFeedback()!!.contains("already succeeded"))
        redirected.observe("omni_link", args("launcher.get_layout"), outcome(JSONObject().put("revision", "new")), false)
        assertNull(redirected.completionFeedback())
    }

    @Test fun homeMutationsRequireLatestExpectedRevision() {
        val ledger = objectiveLedger("Organize launcher home screen")
        val layoutArgs = mapOf(
            "action" to "execute_capability",
            "action_name" to "launcher.get_layout",
            "json_payload" to "{}"
        )
        ledger.observe("omni_link", layoutArgs,
            outcome(JSONObject().put("revision", "rev-1")), false)

        val base = mapOf("action" to "execute_capability", "action_name" to "launcher.set_grid")
        assertNotNull(ledger.checkTool("omni_link", base + ("json_payload" to """{"revision":"rev-1","rows":5,"columns":5}""")))
        assertNotNull(ledger.checkTool("omni_link", base + ("json_payload" to """{"rows":5,"columns":5}""")))
        assertNull(ledger.checkTool("omni_link", base + ("json_payload" to """{"expectedRevision":"rev-1","rows":5,"columns":5}""")))
        assertNotNull(ledger.checkTool("omni_link", base + ("json_payload" to """{"expectedRevision":"stale","rows":5,"columns":5}""")))
    }

    @Test fun followupMutationRequiresFreshReadAfterGridReload() {
        val ledger = objectiveLedger("Organize launcher home screen")
        ledger.observe("omni_link",
            mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout", "json_payload" to "{}"),
            outcome(JSONObject().put("revision", "rev-1")), false)
        ledger.observe("omni_link",
            mapOf("action" to "execute_capability", "action_name" to "launcher.set_grid",
                "json_payload" to """{"expectedRevision":"rev-1","rows":5,"columns":5}"""),
            outcome(JSONObject().put("reloadScheduled", true)), false)

        val folderArgs = mapOf("action" to "execute_capability", "action_name" to "launcher.create_home_folder",
            "json_payload" to """{"expectedRevision":"rev-1","title":"Tools","itemIds":[22,33]}""")
        assertNotNull(ledger.checkTool("omni_link", folderArgs))

        ledger.observe("omni_link",
            mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout", "json_payload" to "{}"),
            outcome(JSONObject().put("revision", "rev-2")), false)
        val freshFolderArgs = folderArgs + ("json_payload" to """{"expectedRevision":"rev-2","title":"Tools","itemIds":[22,33]}""")
        assertNull(ledger.checkTool("omni_link", freshFolderArgs))
    }

    @Test fun paginatedLayoutMustBeFullyReadBeforeHomeMutation() {
        val ledger = objectiveLedger("Organize launcher home screen")
        val layoutArgs = mapOf(
            "action" to "execute_capability",
            "action_name" to "launcher.get_layout",
            "json_payload" to "{}"
        )
        ledger.observe("omni_link", layoutArgs,
            outcome(JSONObject().put("revision", "rev-1").put("total", 56).put("nextOffset", 40)), false)

        val mutationArgs = mapOf(
            "action" to "execute_capability",
            "action_name" to "launcher.set_grid",
            "json_payload" to """{"expectedRevision":"rev-1","rows":5,"columns":5}"""
        )
        val blocked = ledger.checkTool("omni_link", mutationArgs)
        assertNotNull(blocked)
        assertTrue(blocked!!.contains("offset=40"))
        val wrongPage = ledger.checkTool("omni_link",
            layoutArgs + ("json_payload" to """{"offset":20}"""))
        assertNotNull(wrongPage)
        assertTrue(wrongPage!!.contains("expected offset=40"))

        ledger.observe("omni_link",
            layoutArgs + ("json_payload" to """{"offset":40}"""),
            outcome(JSONObject().put("revision", "rev-1").put("total", 56).put("nextOffset", -1)), false)
        assertNull(ledger.checkTool("omni_link", mutationArgs))
    }

    @Test fun revisionChangeDuringLayoutPagingRestartsFromFirstPage() {
        val ledger = objectiveLedger("Organize launcher home screen")
        val initial = mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout", "json_payload" to "{}")
        ledger.observe("omni_link", initial,
            outcome(JSONObject().put("revision", "rev-1").put("nextOffset", 40)), false)

        ledger.observe("omni_link", initial + ("json_payload" to """{"offset":40}"""),
            outcome(JSONObject().put("revision", "rev-2").put("nextOffset", -1)), false)

        val mutation = mapOf("action" to "execute_capability", "action_name" to "launcher.set_grid",
            "json_payload" to """{"expectedRevision":"rev-2","rows":5,"columns":5}""")
        assertNotNull(ledger.checkTool("omni_link", mutation))
        assertNotNull(ledger.checkTool("omni_link",
            initial + ("json_payload" to """{"offset":40}""")))
        assertNull(ledger.checkTool("omni_link",
            initial + ("json_payload" to """{"offset":0}""")))

        ledger.observe("omni_link", initial + ("json_payload" to """{"offset":0}"""),
            outcome(JSONObject().put("revision", "rev-2").put("nextOffset", 40)), false)
        ledger.observe("omni_link", initial + ("json_payload" to """{"offset":40}"""),
            outcome(JSONObject().put("revision", "rev-2").put("nextOffset", -1)), false)
        assertNull(ledger.checkTool("omni_link", mutation))
    }

    @Test fun mutationReadbackMustFinishAllPagesBeforeVerification() {
        val ledger = objectiveLedger("Organize launcher home screen")
        val layout = mapOf("action" to "execute_capability", "action_name" to "launcher.get_layout", "json_payload" to "{}")
        ledger.observe("omni_link", layout, outcome(JSONObject().put("revision", "rev-1")), false)
        val mutation = mapOf(
            "action" to "execute_capability",
            "action_name" to "launcher.set_grid",
            "json_payload" to """{"expectedRevision":"rev-1","rows":5,"columns":5}"""
        )
        ledger.observe("omni_link", mutation, outcome(JSONObject().put("reloadScheduled", true)), false)
        assertNotNull(ledger.completionFeedback())

        ledger.observe("omni_link", layout,
            outcome(JSONObject().put("revision", "rev-2").put("nextOffset", 40)), false)
        assertNotNull(ledger.completionFeedback())

        ledger.observe("omni_link",
            layout + ("json_payload" to """{"offset":40}"""),
            outcome(JSONObject().put("revision", "rev-2").put("nextOffset", -1)), false)
        assertNull(ledger.completionFeedback())
    }

    /**
     * The ledger for one turn. Tests that are about the objective alone pass no earlier conversation;
     * the production constructor has no single-argument form, so a caller cannot hand it the
     * concatenation of earlier intent and objective that used to decide unrelated turns.
     */
    private fun objectiveLedger(objective: String, recentIntent: String = "") =
        LauncherExecutionLedger(objective, recentIntent)
}
