# Guardian — Cloud Build (GitHub Actions)

The Guardian Android apps cannot be compiled in Sunny's sandbox
(Gradle cannot download dependencies there). Instead they are built
in the cloud with GitHub Actions — free for public repos.

## What happens

Every push to `main` runs `.github/workflows/android.yml`:

1. Checks out the code.
2. Sets up JDK 17 + Gradle 8.13.
3. Builds `:parent:assembleDebug` and `:child:assembleDebug`.
4. Uploads both debug APKs as downloadable artifacts
   (`guardian-parent-debug`, `guardian-child-debug`).

No `google-services.json` is needed to compile — the Google Services
plugin is only applied when the file exists. Firebase only runs on
the phone, not at compile time.

## One-time setup (needs the user's GitHub account)

1. Sign in to GitHub (`gh auth login --web` — enter the shown code
   at github.com/device).
2. Create a repo, e.g. `guardian` (public is free; private also works
   for Actions on the free plan, with 2,000 minutes/month).
3. Push this project to the repo's `main` branch.
4. Open the repo → Actions tab → the first run builds both APKs.

## Getting the APKs onto phones

1. In the Actions run, download the two artifacts (ZIPs).
2. Unzip, send the APK files to the phones.
3. On each phone: allow "Install unknown apps" for the browser/files
   app once, then open the APK to install.

## Notes

- The debug APKs are unsigned test builds — fine for family use.
  A signed release APK (for the Play Store) needs a keystore and is
  a later step.
- The real `google-services.json` files (one per app) must be added
  to `parent/` and `child/` before Firebase works on the phones.
  They are git-ignored and must never be committed to a public repo.
- If a build fails, the Actions log shows the exact Gradle error —
  copy it back to the ChatGPT chat for a fix.
