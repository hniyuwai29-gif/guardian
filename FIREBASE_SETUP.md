# Guardian - Firebase Setup

Firebase is configured using:

- Firebase Authentication
- Cloud Firestore
- Firebase Cloud Messaging

## Current status

google-services.json has not been added yet.

The Google Services Gradle plugin is conditionally
applied in both Android application modules.

## Step 1 - Create Firebase project

1. Open https://console.firebase.google.com/
2. Create a Firebase project.
3. Open Project Settings.
4. Add an Android application.

## Step 2 - Register the Parent app

Android package name:

com.sunny.guardian.parent

Download its google-services.json file.

Place it here:

parent/google-services.json

## Step 3 - Register the Child app

Add another Android application to the SAME
Firebase project.

Android package name:

com.sunny.guardian.child

Download its google-services.json file.

Place it here:

child/google-services.json

IMPORTANT:

The Parent and Child applications need their
own configuration files because their application
IDs are different.

Do not rename either configuration file.

## Step 4 - Enable Firebase services

In Firebase Console, enable:

1. Authentication
2. Cloud Firestore
3. Cloud Messaging

Authentication providers and Firestore security
rules will be configured in later development steps.

## Firestore rules (Step 5 — complete file, authoritative)

The complete rules live in `firestore.rules` at the project root
(written in Step 5). Publish THAT file in Firebase Console →
Firestore Database → Rules. It covers families, usageReports and
rules collections, and supersedes the Step 4 snippet below, which
is kept here only as history.

### Step 4 snippet (superseded by firestore.rules)

```javascript
match /families/{familyId}/usageReports/{reportId} {

    allow read: if request.auth != null
        && get(
            /databases/$(database)/documents/families/$(familyId)
        ).data.parentUid == request.auth.uid;

    allow write: if false;
}
```

## Step 5 - Sync Gradle

Open Android Studio.

Select:

File > Sync Project with Gradle Files

The Google Services Gradle plugin will now be
applied automatically to both app modules.

## Important

Do not commit real google-services.json files
to a public Git repository.

Add these entries to .gitignore:

parent/google-services.json
child/google-services.json

## Step 8 — Deploy Lock now

Enable the Anonymous sign-in provider in Firebase Authentication and create the default Firestore database. Enable the Firebase Cloud Messaging API. Deploy the repository rules and callable Cloud Function using a Firebase project on the Blaze plan:

```sh
firebase deploy --only firestore:rules,functions:lockChildNow --project YOUR_PROJECT_ID
```

The default function region is `us-central1`, which the parent app uses. The Cloud Function uses the project's runtime identity to send FCM messages. If using a custom runtime service account, grant it permission to send FCM messages in the project.

Add the real per-app `google-services.json` files described above, rebuild and install both apps, pair them, and open Guardian on the child once so it can register its FCM token. Enable the child Accessibility service, accept Guardian's app-blocking disclosure, and grant Usage Access for the daily app limit.

The daily limit counts foreground time in non-system apps from local midnight. A zero limit disables it. Downtime starts inclusively and ends exclusively in the child's local time, including overnight schedules. Equal start and end times define an empty interval. Configure both settings through the existing `families/{familyId}/rules/current` fields. A manual lock lasts until the next local midnight. Undelivered FCM lock commands expire after five minutes. The parent confirmation means FCM accepted the send. Verify enforcement on the paired child device after deployment.

## Step 9 - Gallery

Use the same Firebase project and the two app-specific configuration files
described above. Enable Anonymous sign-in for pairing, create the default
Cloud Firestore database, and provision the default Cloud Storage bucket.
Check that both app configs reference that project and bucket.

Deploy the updated `firestore.rules` and `storage.rules` using
`firebase deploy --only firestore:rules,storage` with the intended project
selected. Accept Firebase's prompt to grant Storage rules access to
Firestore. The Storage rules read family membership from the default
Firestore database on each authorized photo request.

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

Register both Android apps in the same Firebase project and supply their
app-specific `google-services.json` files. Enable Anonymous Authentication,
Firestore, Cloud Storage, Cloud Messaging, and Cloud Functions. Use the
default Firestore database and Storage bucket, and grant Storage rules their
requested Firestore access. The callables run in `us-central1` and need the
same FCM send permissions as `lockChildNow`.

```sh
firebase deploy --only firestore:rules,storage,functions:openAudioSession,functions:closeAudioSession --project YOUR_PROJECT_ID
```

In the default Cloud Storage bucket, add a lifecycle Delete rule with
Age set to 1 day, Matches prefix set to `families/`, and Matches suffix
set to `.guardian-audio.pcm`. Keep any existing gallery lifecycle rules
and review the bucket's soft-delete retention. The parent app downloads
through the authenticated Storage SDK during the session. The bucket
policy controls when expired audio objects are deleted.

Rebuild both apps, pair them, open the child app to register its FCM token,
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
Firebase relays one-second PCM buffers as they are captured. Playback has
network-dependent delay and skips stale chunks if it falls behind. There
is no clip history. The child must approve each session from the visible
app. Android restricts background starts of microphone foreground
services because microphone access is a while-in-use permission.
High-priority FCM does not itself grant background microphone access,
so the message only posts the approval notification.
Android 12 and later also show the system microphone indicator during use,
and the app cannot suppress it.

## Step 12 - Remote Camera snapshots

Use the same Firebase project, two Android app registrations and per-app
`google-services.json` files described above. Enable Anonymous Authentication,
the default Firestore database and Storage bucket, Cloud Messaging, and
Cloud Functions. Enable the FCM API for the callable's runtime identity and
grant Storage rules access to Firestore when prompted.

```sh
firebase deploy --only firestore:rules,storage,functions:requestCameraSnapshot --project YOUR_PROJECT_ID
```

Pair the apps and open the child app so it can register its FCM token. In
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
background. High-priority FCM does not grant camera access in that context,
regardless of the streaming transport. A continuous live stream would use
battery and mobile data continuously while running.

## Screen View LIVE (Step 13)

Configure both Android apps in the same Firebase project with their
app-specific `google-services.json` files. Enable Anonymous Authentication,
Cloud Firestore, Cloud Storage, Cloud Messaging, and Cloud Functions. Use the
default Firestore database and grant cross-service reads when deploying
Storage rules.

```sh
firebase deploy --only firestore:rules,storage,functions:openScreenSession,functions:closeScreenSession --project YOUR_PROJECT_ID
```

Add a Storage bucket lifecycle Delete rule with Age set to 1 day, Matches
prefix set to `families/`, and Matches suffix set to `.guardian-screen.jpg`.
Keep the bucket's existing lifecycle rules and review its soft-delete
retention. Live capture attempts to delete old frames and the latest frames
on stop. Lifecycle cleanup covers files left by crashes or failed deletes.
Authenticated viewer reads require the matching active session.

1. Rebuild and pair the two apps. Open the child app so it registers its
   FCM token. Enable its notifications and the screen-sharing channel.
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

Deploy the updated rules to the Firebase project used by both paired apps.

```sh
firebase deploy --only firestore:rules --project YOUR_PROJECT_ID
```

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

Deploy the updated Firestore and Storage rules. To enable push notifications,
deploy the Firestore trigger and enable Firebase Cloud Messaging in the same
Firebase project. Function deployment requires a Blaze project. Configure
Firebase Storage and grant its rules access to the default Firestore database
if prompted.

```sh
firebase deploy --only firestore:rules,storage
firebase deploy --only functions:notifyParentOfImageAlert
```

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
Enable notifications from the tab for optional push alerts. Push payloads
carry alert identifiers only. The tab works with the deployed rules even when
push delivery is disabled.

To check on paired devices, leave one photo in the gallery from before the
cutoff, then add a new ordinary swimwear photo likely to receive the model's
label. Check for the child scan notification, the parent's new alert and
thumbnail, and the push after enabling notifications. Confirm the old photo is
absent. Disable the child's scan notification channel and confirm scans pause.
