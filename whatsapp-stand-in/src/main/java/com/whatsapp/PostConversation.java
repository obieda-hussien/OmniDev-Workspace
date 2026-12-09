package com.whatsapp;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import androidx.core.app.RemoteInput;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

import androidx.core.app.NotificationCompat;
import androidx.core.app.Person;
import androidx.core.content.pm.ShortcutInfoCompat;
import androidx.core.content.pm.ShortcutManagerCompat;
import androidx.core.graphics.drawable.IconCompat;

import java.util.Collections;

public final class PostConversation extends Activity {
    private static final String TAG = "StandInPost";
    private static final String CHANNEL_ID = "stand-in-messages";
    private static final int NOTIFICATION_PERMISSION_REQUEST = 1;
    private static final int ICON = android.R.drawable.sym_action_chat;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            if (state == null) {
                requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS},
                        NOTIFICATION_PERMISSION_REQUEST);
            }
            return;
        }
        postAndFinish();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != NOTIFICATION_PERMISSION_REQUEST) {
            return;
        }
        if (results.length == 0 || results[0] != PackageManager.PERMISSION_GRANTED) {
            Log.e(TAG, "POST_NOTIFICATIONS denied; conversation was not posted");
            finish();
            return;
        }
        postAndFinish();
    }

    private void postAndFinish() {
        try {
            String conversation = getIntent().getStringExtra("conversation");
            String text = getIntent().getStringExtra("text");
            if (conversation == null || conversation.isEmpty() || text == null) {
                throw new IllegalArgumentException("Pass conversation and text extras");
            }
            post(conversation, text);
            Log.i(TAG, "Posted fixture conversation");
        } catch (RuntimeException failure) {
            Log.e(TAG, "Could not post fixture conversation", failure);
        } finally {
            finish();
        }
    }

    @SuppressLint("MissingPermission") // Permission is checked or granted before calling this method.
    private void post(String conversation, String text) {
        Person owner = new Person.Builder().setName("Owner").setKey("owner").build();
        Person sender = new Person.Builder().setName("Instinct").setKey("instinct").build();
        ShortcutInfoCompat shortcut = new ShortcutInfoCompat.Builder(this, conversation)
                .setShortLabel("Instinct")
                .setIcon(IconCompat.createWithResource(this, ICON))
                .setIntent(new Intent(Intent.ACTION_VIEW, null, this, PostConversation.class)
                        .putExtra("conversation", conversation).putExtra("text", text))
                .setPerson(sender)
                .setLongLived(true)
                .setCategories(Collections.singleton("com.whatsapp.category.CONVERSATION"))
                .build();
        if (!ShortcutManagerCompat.pushDynamicShortcut(this, shortcut)) {
            throw new IllegalStateException("Could not publish conversation shortcut");
        }

        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "Fixture conversations", NotificationManager.IMPORTANCE_DEFAULT));
        }
        RemoteInput remoteInput = new RemoteInput.Builder("stand_in_reply")
                .setLabel("Reply")
                .setAllowFreeFormInput(true)
                .build();
        PendingIntent pendingIntent = PendingIntent.getBroadcast(this, conversation.hashCode(),
                new Intent(this, StandInReplyReceiver.class)
                        .putExtra("conversation", conversation)
                        .setAction("com.whatsapp.STAND_IN_REPLY"),
                PendingIntent.FLAG_UPDATE_CURRENT
                        | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0));
        manager.notify(conversation, 1, new NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(ICON)
                .setShortcutId(conversation)
                .setShortcutInfo(shortcut)
                .setStyle(new NotificationCompat.MessagingStyle(owner)
                        .setGroupConversation(false)
                        .addMessage(text, System.currentTimeMillis(), sender))
                .addAction(new NotificationCompat.Action.Builder(ICON, "Reply", pendingIntent)
                        .addRemoteInput(remoteInput)
                        .setSemanticAction(NotificationCompat.Action.SEMANTIC_ACTION_REPLY)
                        .setShowsUserInterface(false)
                        .build())
                .build());
    }
}
