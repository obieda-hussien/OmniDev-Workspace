package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.tools.ToolFacts
import com.omnidev.workspace.data.tools.VideoLaunch

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.model.ToolCall

/** Resolve corrections only inside the current conversation. Never replay a historical tool call. */
internal object VideoRequest {
    const val PACKAGE = "com.google.android.youtube"
    const val SOCIAL = "social_media_video"
    private const val PLAY = "play"
    private val correction = Regex("""(?i)(?:(?:لا[،, ]+)?(?:ما?تستخدمش|بلاش|لا تستخدم)\s+(?:الاداة|الأداة|الاداه|الأداه|social_media_video)(?: دي)?|(?:do not|don't) use (?:that tool|social_media_video))(?:[،, .]+(?:اتحكم (?:في|فى) (?:تلفوني|تليفوني|الموبايل)|(?:use|control) my phone))?[.!؟ ]*""")
    private val phone = Regex("""(?i)(?:اتحكم (?:في|فى) (?:تلفوني|تليفوني|الموبايل)|(?:use|control) my phone)(?: instead)?[.!؟ ]*""")
    private val missed = Regex("""(?i)(?:مشوفتش|ماشوفتش|لسه مفتحتش|لسه مشوفتش|you didn't open|i still haven't seen)\s+(?:the )?(?:فيديو(?: ال?يوتيوب| يوتيوب)?|youtube video)(?: برد[هو])?[.!؟ ]*""")
    private val open = Regex("""(?i)\b(?:open|play|watch)\b|افتحه|شغله|افتح الفيديو|شغل الفيديو""")
    private val summary = Regex("""(?i)summari[sz]e|summary|ملخصه|لخصه|لخص الفيديو""")
    /** A YouTube video id, so a link counts as the same video even when its tracking parameters differ. */
    private val videoId = Regex(
        """(?:https?://)?(?:(?:www\.|m\.)?youtube\.com/(?:watch\?v=|shorts/|live/)|youtu\.be/)([\w-]{11})""",
        RegexOption.IGNORE_CASE
    )

    fun resolve(current: String, history: List<ChatMessage>): String? {
        var device = false
        fun follows(text: String): Boolean {
            if (text.length > 240) return false
            if (correction.matches(text) || phone.matches(text)) {
                device = true
                return true
            }
            return ExecutionEnvironmentContext.isResume(text) || missed.matches(text)
        }
        if (!follows(current.trim())) return null
        for (turn in history.asReversed().asSequence().filter { it.role == MessageRole.USER }.take(12)) {
            val text = (turn.userInput ?: turn.content).trim()
            if (follows(text)) continue
            if (text.length !in 1..2000 || !DeviceWorkflow.youtubeSearch(text)) return null
            return if (device) "$text\nControl my phone instead." else text
        }
        return null
    }

    fun requiresAgent(input: String, history: List<ChatMessage>): Boolean =
        tracked(resolve(input, history) ?: input)

    fun deviceOnly(goal: String) = goal.lineSequence().any {
        correction.matches(it.trim()) || phone.matches(it.trim())
    } && DeviceWorkflow.youtubeSearch(goal)

    fun needsOpen(goal: String) = open.containsMatchIn(goal)
    fun needsSummary(goal: String) = summary.containsMatchIn(goal)
    fun tracked(goal: String) = DeviceWorkflow.youtubeSearch(goal) &&
        (deviceOnly(goal) || needsOpen(goal) || needsSummary(goal))

    /**
     * A play call is only for a link this conversation already has: the user's own words, or a video
     * result this run produced (a search hit or a get_info answer). Not any tool output - a link that
     * came from a fetched page was written by whoever wrote that page, and playing it would act on
     * their argument rather than the user's.
     */
    fun unprovenancedPlay(calls: List<ToolCall>, userWords: String, videoLinks: Set<String>): String? {
        for (call in calls) {
            if (call.name != SOCIAL || call.arguments["action"]?.trim()?.lowercase() != PLAY) continue
            val url = call.arguments["url"]?.trim().orEmpty()
            if (url.isEmpty()) continue
            if (seen(url, userWords) || videoLinks.any { same(it, url) }) continue
            return "Nothing ran. The play action opens a link this conversation has not seen: " +
                "${url.take(200).replace(Regex("[\\r\\n\\t]"), " ")} appears in neither the user's request " +
                "nor a search_youtube or get_info result in this run. Search for it first, or ask the user for the link."
        }
        return null
    }

    /** The same video counts even when one side carries tracking parameters the other does not. */
    private fun same(one: String, other: String): Boolean {
        if (one.equals(other, ignoreCase = true)) return true
        val oneId = videoId.find(one)?.groupValues?.get(1)
        val otherId = videoId.find(other)?.groupValues?.get(1)
        if (oneId != null && otherId != null) return oneId.equals(otherId, ignoreCase = true)
        return bare(one).equals(bare(other), ignoreCase = true)
    }

    private fun bare(url: String) = url.substringBefore('?').substringBefore('#')

    private fun seen(url: String, text: String): Boolean {
        if (text.isBlank()) return false
        if (text.contains(url, ignoreCase = true)) return true
        val id = videoId.find(url)?.groupValues?.get(1) ?: return text.contains(bare(url), ignoreCase = true)
        return text.contains(id, ignoreCase = true)
    }

    fun blocked(goal: String, calls: List<ToolCall>): String? {
        if (!tracked(goal)) return null
        if (deviceOnly(goal) && calls.any { it.name == SOCIAL })
            return "Nothing ran. The user rejected the video service. Use permitted device controls only."
        if (calls.any { it.name == "app_manager_tool" && it.arguments["action"] == "launch_app" &&
                it.arguments["packageName"] != PACKAGE })
            return "Nothing ran. The requested topic is a YouTube query, not an application to launch."
        return null
    }

    const val GUIDANCE = "Use the topic from the original user request as a query, never as an app name. " +
        "Inspect the current YouTube screen with semantic_ui dump_tree. Use observed node IDs for search, type the query, submit and inspect results. Every click declares its postcondition, for example {\"appears\":\"<text the next screen shows>\"}. " +
        "Select a matching result if requested and verify its title and player. For a summary read actual transcript text, then summarize it. " +
        "Never infer content from a title. If access is unavailable report the exact missing stage and blocker."
}

/** Ephemeral, task-local observations. Never persist a UI tree, transcript or raw search query here. */
internal class VideoProgress(private val goal: String) {
    private val device = VideoRequest.deviceOnly(goal)
    private val candidates = mutableSetOf<String>()
    private val contents = mutableSetOf<String>()
    private var opened: String? = null
    private val failedQueries = mutableListOf<Int>()
    private var results = false
    private var player = false
    private var transcript = false
    private val terms = (topic.find(goal) ?: beforePlatform.find(goal) ?: searchedOnPlatform.find(goal) ?: youtubeFirstSearch.find(goal))
        ?.groupValues?.get(1)?.lowercase()?.let { text ->
        words.findAll(text).map { it.value }.filter { it.length >= 2 }.take(4).toList()
    }.orEmpty()

    private fun matches(text: String) = terms.all { text.contains(it, ignoreCase = true) }

    @Synchronized fun failed(call: ToolCall, seq: Int) {
        if (call.name == VideoRequest.SOCIAL && call.arguments["action"] == "search_youtube" &&
            terms.isNotEmpty() && matches(call.arguments["query"].orEmpty()) && seq !in failedQueries)
            failedQueries.add(seq)
    }

    // A successful YouTube read proves the topic was searched, so it resolves every earlier failed
    // search for that topic rather than only the newest one. Never attach a recovery marker to an
    // unrelated UI observation or an application launch.
    @Synchronized fun recoveredSearch(call: ToolCall, output: String): String {
        if (failedQueries.isEmpty() || call.name != "semantic_ui" || call.arguments["action"] != "dump_tree") return ""
        val nodes = youtubeNodes(output) ?: return ""
        if (!resultMarker.containsMatchIn(nodes) && !playerMarker.containsMatchIn(nodes)) return ""
        val receipt = " resolvedSearch=" + failedQueries.sorted().joinToString(",")
        failedQueries.clear()
        return receipt
    }

    // A tree is usable only when it contains the extracted requested topic.
    private fun youtubeNodes(output: String): String? {
        // A package/activity match without an extracted topic cannot identify the requested video.
        if (terms.isEmpty()) return null
        val body = output.take(32000)
        val header = tree.find(body) ?: return null
        return body.substring(header.range.last + 1).takeIf(::matches)
    }

    // A results screen with a mini-player also shows player controls, so a player marker alone does
    // not prove the requested video is the one playing. Require the topic outside the search field.
    private fun playerObserved(body: String, nodes: String): Boolean {
        if (terms.isEmpty() || !playerMarker.containsMatchIn(nodes)) return false
        val activity = screenOf(body).orEmpty()
        // Do not accept a results-page mini-player. The matching title must be observed on the
        // dedicated watch/player activity, outside the editable search field.
        if (!activity.contains("watch", ignoreCase = true) && !activity.contains("player", ignoreCase = true))
            return false
        return nodes.lineSequence().any { line -> !searchField.containsMatchIn(line) && matches(line) }
    }

    private fun screenOf(body: String) = screen.find(body)?.groupValues?.get(1)?.trim()

    @Synchronized fun observe(call: ToolCall, result: ToolCallResult) {
        val action = call.arguments["action"]
        if (call.name != VideoRequest.SOCIAL && call.name != "semantic_ui") return
        val body = result.output.take(32000)
        if (call.name == VideoRequest.SOCIAL && !device) {
            if (action == "search_youtube" && matches(call.arguments["query"].orEmpty())) {
                for (item in body.split("\n\n")) {
                    if (matches(item.substringBefore('\n'))) {
                        resultUrl.find(item)?.let { candidates.add(it.groupValues[1]) }
                    }
                }
                return
            }
            val id = videoUrl.matchEntire(call.arguments["url"].orEmpty())?.groupValues?.get(1) ?: return
            if (id !in candidates) return
            if (action == "play") {
                val kind = result.facts[ToolFacts.Video.OUTCOME]
                when {
                    kind == VideoLaunch.Kind.OPENED.name -> opened = id
                    // No fact at all: a result recorded before the facts existed carries only its
                    // sentence. A fact that says refused or failed means nothing was opened.
                    kind == null && body.contains(VideoLaunch.HANDOFF_PREFIX) -> opened = id
                }
            }
            if (action in setOf("get_captions", "summarize") && captionBody.containsMatchIn(body) &&
                !body.contains("No transcript text available")) contents.add(id)
        }
        if (call.name != "semantic_ui" || action != "dump_tree") return
        val nodes = youtubeNodes(body) ?: return
        if (resultMarker.containsMatchIn(nodes)) results = true
        if (playerObserved(body, nodes)) {
            results = true
            player = true
            if (transcriptMarker.containsMatchIn(nodes) && timedLine.findAll(nodes).take(2).count() == 2)
                transcript = true
        }
    }

    @Synchronized fun missing(): List<String> = buildList {
        if (!results && candidates.isEmpty()) add("Verify matching YouTube results on screen or report why search is blocked.")
        if (VideoRequest.needsOpen(goal) && opened == null && !player)
            add("Open the requested video and verify it. Launching an app is insufficient.")
        if (VideoRequest.needsSummary(goal) && !transcript &&
            (if (VideoRequest.needsOpen(goal)) opened !in contents else contents.isEmpty()))
            add("Read the selected video's transcript before summarizing, or report that content is unavailable.")
    }

    companion object {
        fun resolves(tool: String, target: String, seq: Int, laterTool: String, laterTarget: String): Boolean {
            if (tool != VideoRequest.SOCIAL || target != "action=search_youtube" || laterTool != "semantic_ui") return false
            val marker = "action=dump_tree resolvedSearch="
            if (!laterTarget.startsWith(marker)) return false
            return laterTarget.removePrefix(marker).split(',').any { it.trim().toIntOrNull() == seq }
        }

        private val topic = Regex("""(?i)(?:يوتيوب\s+(?:لـ?|عن)\s*|youtube(?: video)?\s+(?:about|for|on)\s+)(.+?)(?=\s+(?:و?\s*(?:افتح|شغل|قولي|لخص)|and\b|then\b)|[،,\n.!؟]|$)""")
        private val beforePlatform = Regex("""(?i)(?:video about|video for|فيديو عن)\s+(.+?)\s+(?:on youtube|على ال?يوتيوب|على يوتيوب)""")
        private val searchedOnPlatform = Regex("""(?i)(?:\b(?:search|find|look)\s+(?:for\s+)?|(?:ابحث|تبحث|دور|دورلي|ابحثلي)\s*(?:لي)?\s*(?:عن|على|علي|في)?\s*)(.+?)\s+(?:on|in|على|في|علي)\s+(?:the\s+)?(?:youtube|يوتيوب)""")
        // Also accept the common reverse ordering: "Search YouTube <topic> and open it".
        private val youtubeFirstSearch = Regex("""(?i)\b(?:search|find|look)\s+(?:for\s+)?(?:on\s+)?(?:the\s+)?youtube\s+(?:for\s+)?(?!and\b|then\b|open\b|play\b|watch\b|summari[sz]e\b)(.+?)(?=\s+(?:and|then)\s+(?:open|play|watch|summari[sz]e)\b|[،,\n.!؟]|$)""")
        private val words = Regex("""[\p{L}\p{N}]+""")
        private const val VIDEO = """https://(?:(?:www\.|m\.)?youtube\.com/watch\?v=|youtu\.be/)([\w-]{11})(?:[&?][^\s]*)?"""
        private val videoUrl = Regex(VIDEO)
        private val resultUrl = Regex("""(?m)^[ \t]*URL[ \t]*:[ \t]*$VIDEO[ \t]*$""")
        private val captionBody = Regex("""(?s)📝 (?:Captions \[[^\n]+]|Transcript summary):\s*\S.{20,}""")
        private val tree = Regex("""(?m)^── Semantic UI Tree ──\nApp: com\.google\.android\.youtube(?: / [^\n]*)?\nNodes: [1-9]\d* extracted / \d+ total""")
        private val resultMarker = Regex("""(?i)\bviews\b|مشاهدة|مشاهدات""")
        private val playerMarker = Regex("""(?i)\bpause video\b|\bvideo player\b|إيقاف الفيديو مؤقت|مشغل الفيديو|player_control""")
        private val transcriptMarker = Regex("""(?i)\btranscript\b|النص المكتوب|نص الفيديو""")
        private val screen = Regex("""(?m)^App: com\.google\.android\.youtube / (.+)$""")
        private val searchField = Regex("""(?i)edittext|searchview|search box|search field|\bsearch\b|بحث|شريط البحث""")
        private val timedLine = Regex("""(?m)\b\d{1,2}:\d{2}\b[^\n]{8,}""")
    }
}
