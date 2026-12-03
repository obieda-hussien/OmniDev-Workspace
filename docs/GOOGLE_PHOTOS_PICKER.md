# Choose photos in Chat

Open Chat → **Conversation tools** → **Choose photos**. Android opens its image-only system picker (or the AndroidX document-picker fallback). If Android exposes Google Photos as its cloud media provider, the selection can include photos available through that provider. Which providers and photos are visible is controlled by Android and the device, not by Workspace.

Only the one selected image URI is provided to Workspace. Cancel adds nothing. The URI is not granted persistence by Workspace, is accepted only for the originating chat, and is copied into the existing local draft-attachment store. The user must still send the draft to submit it. **Attach files** is unchanged.

This is not direct Google Photos OAuth, library browsing by agents, sync, uploads, or access to album history. No Google credential or new Android storage permission is requested. Direct integration would require enabling Google's Picker API and configuring the Android OAuth client, requesting only `photospicker.mediaitems.readonly`, creating an expiring user-initiated session, using Google's picker URL, then listing items only once that same session reports a selection. Keep that separate from linked account toggles until the full flow is testable.

References: [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photopicker), [Google Photos Picker API sessions](https://developers.google.com/photos/picker/guides/sessions).

Device verification: open Choose photos, select or cancel on Android 11 and a current Android version, confirm only a manually selected image appears as an unsent draft, confirm a conversation switch discards the old result, and try a cloud item if a cloud photo provider is configured.
