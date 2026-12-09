package com.whatsapp;

import android.app.RemoteInput;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

public final class StandInReplyReceiver extends BroadcastReceiver {
    private static final String TAG = "StandInReply";
    private static final String RESULT_KEY = "stand_in_reply";

    @Override
    public void onReceive(Context context, Intent intent) {
        String conversation = intent.getStringExtra("conversation");
        Bundle results = RemoteInput.getResultsFromIntent(intent);
        CharSequence reply = results == null ? null : results.getCharSequence(RESULT_KEY);
        String text = reply == null ? null : reply.toString();
        if (text == null || text.trim().isEmpty()) {
            Log.i(TAG, "received empty reply");
            return;
        }
        Log.i(TAG, "received conversation=" + conversation + " text=" + text);
    }
}
