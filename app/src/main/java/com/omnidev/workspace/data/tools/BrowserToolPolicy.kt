package com.omnidev.workspace.data.tools

/** Named page operations are separate from arbitrary script and session-secret access. */
object BrowserToolPolicy {
    val liteActions = setOf(
        "new_session", "new_incognito_session", "list_sessions", "switch_session", "close_session", "destroy_all",
        "navigate", "back", "forward", "reload", "get_current_url", "get_title", "get_readiness_score",
        "get_dom", "get_html", "find_element", "find_all", "count_elements", "click", "type_text", "fill_form",
        "submit_form", "scroll_to", "select_option", "hover", "clear_input", "wait_for_element", "wait_for_text",
        "wait_for_network_idle", "wait_ms", "wait_for_url_change", "screenshot", "extract_links", "extract_table",
        "extract_meta", "extract_text", "extract_json"
    )
    val allActions = liteActions + setOf(
        "destroy", "execute_js", "get_cookies", "set_cookie", "clear_cookies", "get_local_storage",
        "set_local_storage", "clear_local_storage", "set_user_agent", "inject_css", "inject_js_persistent",
        "get_network_log", "set_block_domains", "set_min_readiness_score"
    )
    /** Keep these in sync with required parameters in the browser dispatch. */
    internal val requiredActionsByParameter = mapOf(
        "url" to listOf("navigate"),
        "session_id" to listOf("switch_session"),
        "js_code" to listOf("execute_js", "inject_js_persistent"),
        "selector" to listOf("find_element", "find_all", "count_elements", "click", "hover",
            "clear_input", "submit_form", "select_option", "wait_for_element"),
        "text" to listOf("type_text", "wait_for_text"),
        "fields" to listOf("fill_form"),
        "cookie_name" to listOf("set_cookie"),
        "cookie_value" to listOf("set_cookie"),
        "storage_key" to listOf("get_local_storage", "set_local_storage"),
        "storage_value" to listOf("set_local_storage"),
        "user_agent" to listOf("set_user_agent"),
        "css" to listOf("inject_css"),
        "domains" to listOf("set_block_domains"),
        "option_value" to listOf("select_option"),
        "min_score" to listOf("set_min_readiness_score")
    )

    internal fun bindActionRequirements(parameter: ToolParameter): ToolParameter =
        parameter.copy(requiredForActions = requiredActionsByParameter[parameter.name].orEmpty())

    val mutations = setOf("click", "type_text", "fill_form", "submit_form", "select_option", "clear_input")
    fun allowed(tier: String, action: String) = when (tier) {
        "LITE" -> action.lowercase(java.util.Locale.ROOT) in liteActions
        "NORM", "PRO", "OEM", "ADMIN" -> action.lowercase(java.util.Locale.ROOT) in allActions
        else -> false
    }
}
