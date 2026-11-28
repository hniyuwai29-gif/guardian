# Guardian — Project Notes (Sunny)

## What this is
Parental control app scaffold (step 1 of 10), written by ChatGPT web (GML Plus account)
on 2026-11-28. Chat: https://chatgpt.com/c/6b0ac107-b8a4-83ec-9ed7-59dd33224a34

## Structure
- `:core` — shared models + Firebase helpers (package com.sunny.guardian.core)
- `:parent` — parent app, applicationId com.sunny.guardian.parent
- `:child` — child app, applicationId com.sunny.guardian.child
- Kotlin + Jetpack Compose, minSdk 26, targetSdk 36, Gradle version catalog
- Package placeholder: com.sunny.guardian — final app name/package to be chosen by the user later

## Known gaps (do not ignore)
1. **No `gradlew` / `gradlew.bat` scripts** — ChatGPT did not include them. Copy them
   from a fresh Android Studio project, or build from inside Android Studio.
2. **Build NOT verified here** — this sandbox cannot download Gradle dependencies
   (same reason the earlier AAB build failed), so `./gradlew :parent:assembleDebug`
   cannot be run here. Import into Android Studio on a real computer to verify.
3. **No Firebase project yet** — `google-services.json` placeholders only. Create the
   Firebase project (Auth + Firestore + FCM) and place the real files per FIREBASE_SETUP.md.
4. **Firebase setup** — see FIREBASE_SETUP.md for the registration steps.

## Build order (from PLAN.md)
Step 1 scaffolding (done, ChatGPT web GML 2026-11-28) → 2 Data Models + Firebase Sync
(done 2026-11-28, ChatGPT web GML — authoritative version adopted verbatim:
Models.kt with Family/ChildDevice/UsageReport/LocationPoint/Rule/DowntimeSchedule
using @PropertyName + Timestamp, rules at families/{familyId}/rules/current;
RuleRepository.kt with suspend updateRule + observeRule returning StateFlow;
coroutines 1.10.2 core + play-services in the version catalog. Sunny's earlier
step-2 draft (GuardianRepository.kt) was REMOVED to avoid conflicts — ChatGPT's
version is the only one. NOTE: the ChatGPT chat already contains an earlier
partial step-2 attempt AND a Step 3 reply whose Models.kt adds childUid/pairing
fields — do NOT use that Step 3 reply as-is; Step 3 must be written fresh.) →
3 Child Usage Tracking (done 2026-11-28, ChatGPT web GML — fresh reply, saved
verbatim except ChatGPT's own note applied: both R.mipmap.ic_launcher refs in
UsageForegroundService.kt replaced with android.R.drawable.ic_dialog_info.
Files: UsageTrackingConfig.kt, UsageStatsCollector.kt, UsageUploadWorker.kt,
UsageTrackingScheduler.kt, UsageForegroundService.kt, child/build.gradle.kts
(+WorkManager 2.11.0), child AndroidManifest.xml, strings.xml, MainActivity.kt
(guide screen). Firestore path families/{familyId}/usageReports/{reportId},
doc ID = date + SHA-256(package). FAMILY_ID is a placeholder
"REPLACE_WITH_FAMILY_ID" until pairing (step 5) — uploads fail until then.
Build NOT verified here (no Gradle downloads in sandbox).) → 4 Parent Dashboard
(done 2026-11-28, ChatGPT web GML — fresh reply, saved verbatim except one
fix by Sunny: added the missing `import androidx.compose.foundation.lazy.items`
in parent MainActivity.kt — ChatGPT used `items(count = ...)` in the LazyColumn
without importing it, which would not compile. Files: UsageDashboardConfig.kt,
UsageReportRepository.kt, parent/build.gradle.kts (+coroutines-play-services),
parent MainActivity.kt (bar chart top 8 + top 5 list, hourly refresh while
screen is active + manual Refresh). Firestore rules snippet saved in
FIREBASE_SETUP.md (parent read-only for usageReports). FAMILY_ID still the
placeholder until pairing (step 5). Build NOT verified here.) →
5 Pairing (done 2026-11-28, ChatGPT web GML — fresh reply, saved with 3 fixes
by Sunny: (1) ChatGPT's step-5 rewrite of parent/build.gradle.kts DROPPED
`implementation(libs.kotlinx.coroutines.play.services)`, but
UsageReportRepository (parent module) uses kotlinx.coroutines.tasks.await —
restored; (2) same drop in child/build.gradle.kts, but the new
UsageUploadWorker uses .await() — restored; (3) the new parent MainActivity
again used `item`/`items` in LazyColumn without importing them — added both
lazy imports. Files: PairingRepository.kt (core), FamilyPreferences.kt (both
apps), PairingActivity.kt (parent QR show), parent+child MainActivity
(pairing screens), both manifests (CAMERA on child, PairingActivity on
parent), UsageDashboardConfig/UsageTrackingConfig/Scheduler/Worker (real
family ID from SharedPreferences, no placeholder fallback),
firestore.rules (complete file at project root — SUPERSEDES the step-4
snippet in FIREBASE_SETUP.md). QR payload guardian://pair?version=1&familyId=
(43-char random ID); one-time child claim via transaction. Build NOT verified
here.) → 6 Location (done 2026-11-28, ChatGPT web GML — saved with 2 fixes
by Sunny: (1) the "Child Location" button ChatGPT gave for the parent
dashboard used `this@MainActivity` inside the top-level @Composable
UsageDashboardScreen — does not compile there; rewrote with
LocalContext.current; (2) removed the unused FamilyPreferences import from
LocationSharingActivity. Files: SafeZone.kt (core), child location/
(LocationPreferences/Collector/UploadWorker/Scheduler/ForegroundService/
SharingActivity), parent location/ (LocationRepository/DashboardActivity),
child build.gradle.kts + play-services-location 21.3.0 (kept the
coroutines-play-services ALIAS form, ChatGPT's literal string replaced),
both manifests, navigation buttons in both MainActivities, firestore.rules
locations + safeZones matches. ChatGPT chose a coordinate/distance LIST
instead of osmdroid — no map, no API key. Location sharing is explicit
opt-in on the child phone with a persistent notification; Safe Zone status
is computed on parent refresh, NOT a real-time geofence alert; 15-min
interval is a minimum (Doze may delay). First cloud build FAILED
2026-11-28 (all 5 latest runs): :core:compileDebugKotlin —
firebase-auth-25.0.0 was compiled with Kotlin metadata 2.4.0 but the
project used Kotlin 2.2.21. FIX: Kotlin 2.2.21 -> 2.4.0, pushed 21:50.
User then said to use the best/highest version: Kotlin 2.4.0 -> 2.4.21
(highest STABLE, verified 2026-11-28 — 2.5.0 is still pre-release RC2,
GA planned Dec 2026), pushed 21:57. Push helper now skips unchanged files
(git blob SHA compare) so one push triggers one CI run instead of 46.
That 2.4.21 build FAILED 22:03: Kotlin 2.4 makes the old
`kotlinOptions { jvmTarget = "17" }` an ERROR, not a warning —
"Script compilation error" at child/build.gradle.kts:32. FIX 22:08:
migrated all 3 modules (core, parent, child) to
`kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_17) } }`,
pushed; new build running, result pending.) → 7 App Blocking →
8 Downtime + Limits → 9 Polish + Play Policy → 10 Test + Release.

## Code audit 2026-11-28 20:22 (steps 1–4, at user's request — "error မပါအောင်")
Static review only — a real Gradle compile is impossible in this sandbox
(no dependency downloads); final proof still needs Android Studio.
Checked: brace/paren balance on all 17 .kt/.kts files (all OK); every
com.sunny.guardian import resolves to an existing class; package names match
directories; all R.string refs defined in strings.xml; both manifests declare
their launcher MainActivity (child also declares the foreground service +
permissions); :core exposes Firebase via api() so :parent/:child get
FirebaseFirestore transitively; no TODO/FIXME.
ERRORS FOUND + FIXED (2, both in parent MainActivity.kt): ChatGPT used
`items(count = ...)` and `item { ... }` inside LazyColumn without importing
them — added `import androidx.compose.foundation.lazy.items` and
`import androidx.compose.foundation.lazy.item`. Without these the file would
not compile. `getValue`/`setValue` imports flagged by the sweep are NOT
unused — they are required for `by remember { mutableStateOf() }` delegation.
Remaining by design: FAMILY_ID placeholder in 2 files — step 5 pairing
replaces it. Step 5 code gets the same audit when it arrives.

## User direction 2026-11-28 19:09 (corrected 19:14)
"မင်းဘဲ App တည်ဆောက်ပါ" means Sunny is IN CHARGE of building the app — the CODE
is written by ChatGPT (GML Plus account, web chat); Sunny manages the steps,
saves the code and verifies it. (First misread as "Sunny writes the code
herself"; user clarified "ChatGPT နဲ့ ရေးခိုင်း".) "ဖုန်းထဲတခါတည်းထည့်လို့ရအောင်
လုပ်ပေး" — make it installable on the phone. NOTE: a real native APK cannot be
built in this sandbox (Gradle cannot download dependencies). Phone-installable
delivery here = web demo (Add to Home Screen, artifact "Guardian"); the full
native APK needs Android Studio on a real computer (or a cloud build).

## Step 13 — Screen View LIVE

The paired parent can request and stop live viewing from the Burmese screen
tab. The child opens Guardian from the request notification, which directly
opens Android's MediaProjection consent prompt. There is no additional Guardian
approval screen and there is no viewing duration cap. The child can stop from
the ongoing notification, Guardian's in-app status, or Android's own controls.
Capture stops if the app's ongoing notification is removed or disabled.

**Platform finding:** Standard MediaProjection cannot start a new unattended
session from a parent FCM or Firestore request. Android requires a system
consent result and, for this app's target SDK, Android 14+ enforces single-use
projection consent. The result intent carries a live binder token. Storing
the result code or serializing the intent does not grant future access. The
guided setup explains the per-session Android prompt and links to sharing
status. Guardian only passes fresh consent in memory to its foreground
service. See the [Android MediaProjection guidance](https://developer.android.com/media/grow/media-projection#user-consent).

A standalone probe targeting SDK 36 on an Android 14 emulator confirmed the
no-tap behavior without Firebase. Android raised a `SecurityException` when
the probe tried to start a mediaProjection foreground service without
consent. After the Android consent prompt opened, `dumpsys media_projection`
still reported no active projection while the prompt was awaiting input.

The screen stream sends downscaled JPEG frames (up to 640 pixels on the
longer side) through authenticated Firebase Storage. Firestore publishes the
latest complete frame. The viewer skips intermediate frames if it falls
behind. Guardian attempts to delete older frames and clears the viewer on
stop. There is no snapshot feature or frame history. A process interruption
can leave files or a stale session record. The parent can clear a stale
session with Stop. Set the Storage lifecycle fallback described in
[FIREBASE_SETUP.md](FIREBASE_SETUP.md#screen-view-live-step-13).

The Firebase project and the two app-specific `google-services.json` files
are still required to verify FCM, Firestore, Storage, and two-device playback
and stopping. Follow the Step 13 deployment and test procedure.

Build verification for this step passed with system Gradle 8.13 and JDK 17
using `gradle :parent:assembleDebug :child:assembleDebug`.
