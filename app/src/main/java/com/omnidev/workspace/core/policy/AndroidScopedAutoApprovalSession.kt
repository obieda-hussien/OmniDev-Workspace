package com.omnidev.workspace.core.policy

import android.os.SystemClock

/** One in-process rule store; never write these rules to shared settings or task/session storage. */
internal object AndroidScopedAutoApprovalSession {
    val rules = ScopedAutoApproval(SystemClock::elapsedRealtime)
}
