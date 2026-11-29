# Guardian setup

Guardian uses Firebase Authentication, Cloud Firestore, and Firebase Cloud
Messaging on the free Spark plan in `guardian-386b6`. The parent writes remote
commands to Firestore, and the paired child listens for them. All media is
stored in Supabase Storage, including gallery photos, camera snapshots, image
alert thumbnails, audio chunks, and live screen frames.

## Firebase

1. Open project `guardian-386b6` in the Firebase Console. Enable Anonymous
   sign-in in Authentication and confirm the default Firestore database and
   Cloud Messaging API are enabled.
2. In Project Settings, download the app-specific `google-services.json` for
   each Android app. Place the file for `com.sunny.guardian.parent` at
   `parent/google-services.json` and the file for
   `com.sunny.guardian.child` at `child/google-services.json`. Both files are
   git-ignored. Gradle applies the Google Services plugin when each app's file
   is present.
3. Publish the full repository `firestore.rules` file under Firestore
   Database → Rules, or run this command from the repository root:

   ```sh
   firebase deploy --only firestore:rules --project guardian-386b6
   ```

## Supabase Storage

1. Open the **Guardian** project in the Supabase dashboard. Keep the
   `guardian-files` bucket private and confirm Anonymous Sign-Ins are enabled
   in Supabase Auth. The apps use authenticated family membership for media
   access.
2. The live project has
   [`001_family_members_insert.sql`](supabase/migrations/001_family_members_insert.sql)
   applied through the dashboard SQL Editor. This migration updates the
   existing `family_members` table and the private bucket policies. Confirm
   it is applied when verifying the project's setup.
3. Add the project URL and client anon or publishable key to the root
   `local.properties`:

   ```properties
   supabase.url=https://<project-ref>.supabase.co
   supabase.anonKey=<anon-or-publishable-key>
   ```

   Keep `local.properties` out of Git. Use the client key in the Android apps.
4. Sync Gradle, rebuild and install both apps, and pair them before running
   the checks below.

## Lock now

Open Guardian on the paired child to start its command listener. Enable
Guardian's Accessibility service, accept the app-blocking disclosure, and
grant Usage Access for the daily app limit. Send **Lock now** from the parent
and verify that the child locks and the parent shows the acknowledgment.
A manual lock lasts until the next local midnight.

The daily limit counts foreground time in non-system apps from local
midnight. A zero limit disables it. Downtime starts inclusively and ends
exclusively in the child's local time, including overnight schedules.
Equal start and end times define an empty interval. The settings live in
`families/{familyId}/rules/current`.

## Step 9 - Gallery

On two devices, pair the apps, enable photo sharing on the child device,
and grant photo and notification access. Verify that the child displays
the sharing status and ongoing notification, and that the parent can
refresh the Gallery tab and open a thumbnail as a full photo. On Android
14 and later, verify that selected-photo access limits uploads to the
selected images. Stop sharing or disable the notification and check
that new photos are no longer uploaded. Verify that a different family
cannot read those photos or write into the paired family's gallery.

The child considers the 50 most recently added accessible images. The
parent lists up to 50 photos by capture date, falling back to the date
added when capture metadata is missing. Turning sharing off stops future
uploads. Previously uploaded photos remain visible to the paired parent.

## Step 11 - Live Audio Listen

On the paired child, open Guardian to start the command listener
and allow microphone access and the microphone notification channel. Open
the Audio tab on the parent and request a session. Tap the child's Burmese
notification and approve on the child device. Verify that the parent plays
audio while the child is speaking, the child's running notification and
in-app status explicitly identify microphone use, and the child can stop
from either location. Test parent stop, leaving the Audio tab, declining
on the child, playback past one minute, notification dismissal or blocking,
and a signed-in account from another family. If the parent process exits
before it can close a session, reopen the Audio tab and tap Stop to clear it.

Once the child approves, the session runs until either device stops it.
The child uploads one-second PCM chunks to Supabase as they are captured.
Playback has network-dependent delay and skips stale chunks if it falls behind. There
is no clip history. The child must approve each session from the visible
app. Android restricts background starts of microphone foreground
services because microphone access is a while-in-use permission.
A background request posts an approval notification so the child can open
Guardian and approve the session.
Android 12 and later also show the system microphone indicator during use,
and the app cannot suppress it.

## Step 12 - Remote Camera snapshots

On the paired child, open Guardian to start the command listener. In
the child's setup checklist, allow Camera and enable notifications for
the camera channel. In the parent's Camera tab, request each facing,
verify the latest photo and history, and check that a different family
cannot read or upload a snapshot.

A request captures automatically when the child dashboard is visible.
For a background request, open Guardian from the camera notification
within two minutes to start capture. The child can stop capture from the
ongoing Burmese notification or the in-app status. Android 12 and later
show a system camera indicator that apps cannot hide.

Step 12 delivers snapshots. Android treats Camera as a while-in-use
permission and restricts camera foreground services started from the
background.

## Screen View LIVE (Step 13)

Guardian attempts to delete old frames and clears the final frames on stop.

1. Open Guardian on the paired child to start the command listener. Enable
   its notifications and the screen-sharing channel.
2. Request live viewing from the parent's screen tab with the child app in
   the background. Confirm that the parent waits and the child gets a
   notification. Open Guardian from it and accept the Android system dialog.
3. Verify that the parent receives frames as the screen changes, including
   when the child leaves Guardian. Check rotation and verify both child
   status surfaces remain available. Use Stop on the parent and verify that
   frames, capture, and the ongoing notification end. Repeat and use each
   child Stop control. Verify capture stops when the ongoing notification
   is dismissed or disabled. Android can also terminate projection.
4. Start another request and cancel the system dialog. Confirm that the
   request ends and no frame was published. Confirm that a prior consent
   result and a previous session's notification cannot start new captures.
5. Try accessing a session and its frames from an unrelated signed-in account
   and verify the rules deny access. If a device is killed mid-session, use
   Stop in the parent tab to clear the stale session.

## Social Content Detection (Step 20)

The parent's Social Alerts tab creates `families/{familyId}/settings/socialDetection`
when the first keyword is saved. Alerts use `families/{familyId}/socialAlerts`,
ordered by notification time. The query uses Firestore's default single-field
index on `timestamp`. The child starts matching once Firestore confirms the
current keyword list.

1. Pair both apps using their Firebase configuration files. On the child
   device, grant notification access and allow Guardian's notification sync
   indicator.
2. Add a keyword in the parent's Social Alerts tab. Post notifications with
   mixed-case matches in the title and body, then post a non-matching one.
   Verify that each distinct matching keyword produces an alert with its app,
   a short body snippet when available, and the notification time.
3. Remove the keyword and post another matching notification after the settings
   change reaches the child. Verify that no alert appears. Re-add the keyword,
   dismiss or block the indicator, and verify that new uploads pause.

## Inappropriate Image Detection (Step 21)

On the child phone, open Guardian after upgrading and grant photo and
notification access. The photo permission is shared with Gallery Sharing
and can be granted through child setup with Gallery Sharing off. On Android
with selected-photo access, the scan can see only the permitted photos.
The scan pauses when its ongoing notification or photo access is unavailable.
WorkManager requests scans every 30 minutes when connected, subject to Android
scheduling. It processes recent MediaStore additions (up to seven days old)
after pairing. On existing paired installations without a pairing timestamp,
the cutoff is the first open after upgrading. MediaStore records addition time
to the second, so photos from the cutoff second are skipped.

The bundled ML Kit Image Labeling base model runs on-device without a paid
classifier service. The only review signal is the published **Swimwear** label
at confidence **0.80 or higher**. This general-purpose label can flag ordinary
swimwear and miss explicit images. No on-device classifier reliably detects all
explicit content. Review each alert in context.
[ML Kit base-model labels](https://developers.google.com/ml-kit/vision/image-labeling/label-map)

Step 21 uploads only a JPEG thumbnail (at most 192 pixels on its longest edge)
and the file name, capture time (MediaStore addition time when capture time is
absent), and matched label. It does not upload the original. The parent's
Image Alerts tab shows alerts newest first by the time they were flagged.
The tab reads alerts from Firestore and loads their thumbnails from Supabase.

To check on paired devices, leave one photo in the gallery from before the
cutoff, then add a new ordinary swimwear photo likely to receive the model's
label. Check for the child scan notification, the parent's new alert and
thumbnail. Confirm the old photo is absent. Disable the child's scan
notification channel and confirm scans pause.
