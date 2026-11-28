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
