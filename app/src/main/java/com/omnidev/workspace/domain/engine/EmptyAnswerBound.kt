package com.omnidev.workspace.domain.engine

/**
 * Counts answers that carried neither words nor a tool call, and says when to stop asking.
 *
 * The finish gate can ask for a better answer, and that is the loop working: the model produced
 * something and the run asked it to do better. It cannot make a model that answers nothing say
 * something, and every such ask used to buy another turn and charge the request ceiling - which is
 * how a run comes to report that it used its allowance when nothing was ever answered.
 *
 * Only a genuinely empty answer counts. An answer with words is progress the gate may reject, and a
 * tool call is progress the run acts on; both reset the count, so a long legitimate run cannot be
 * stopped by this.
 */
internal class EmptyAnswerBound(private val limit: Int = 3) {

    private var consecutive = 0

    /** How many empty answers have been seen in a row. */
    fun count(): Int = consecutive

    /**
     * Records one answer. [hasContent] is whether the model said anything and [toolCalls] how many
     * calls it made. True means the run has now seen [limit] empty answers in a row and must stop.
     */
    fun record(hasContent: Boolean, toolCalls: Int): Boolean {
        if (hasContent || toolCalls > 0) {
            consecutive = 0
            return false
        }
        consecutive++
        return consecutive >= limit
    }
}
