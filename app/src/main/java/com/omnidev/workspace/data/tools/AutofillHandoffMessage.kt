package com.omnidev.workspace.data.tools

internal object AutofillHandoffMessage {
    fun waitingForBrowserUser(notificationPosted: Boolean): String {
        val notification = if (notificationPosted) "" else " Open Browser Viewer manually; notification could not be posted."
        return "USER_ACTION_REQUIRED: Browser Viewer takeover requested. " +
            "No saved credentials were checked or entered, and sign-in is not verified. " +
            "Stop browser automation until the user completes the step in Browser Viewer. " +
            "If the user chooses a regular tab, Passwords & Autofill is in the browser menu. " +
            "Do not switch a private tab automatically or ask for a password or code in chat." + notification
    }
}
