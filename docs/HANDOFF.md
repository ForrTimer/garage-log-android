# Handoff: Garage Log, moving to a new computer

Written December 23, 2026, for the Claude Code session on Ethan's new main computer. It picks up
from a long session on the old computer. Read this first, then `docs/plus-launch-steps.md` and
`docs/play-store-listing.md`.

The repo is **public**, so this file has no secrets, IDs or personal details. Those stay in the
gitignored files listed under "Copy by hand".

## How to work with Ethan

- **Never type, paste or read API keys or passwords.** Ethan enters them himself. You may create a
  key in a web console (with the Chrome extension) but must never read or type its value.
- **Ask before you push to GitHub or install on a phone.** He approves each time.
- **Back up a phone's app data before installing** (see "Phones" below).
- **Never get around a phone's lock screen.** If it locks mid-task, ask him to unlock it.
- **Console tasks:** Ethan lets you do Firebase and Google Cloud console steps yourself with Claude
  in Chrome, rather than writing him instructions.
- If a permission check blocks an action, don't work around it. Ask him.
- Don't put his VIN in chat or in files.
- Use they/them for Ethan and Jamie in anything you write.
- He likes plain step-by-step instructions with exact menu names, and short status updates.

## Where things stand

- `main` is pushed: the last commit was "Support email createakapp@gmail.com in the pages, listing
  and Report link". Everything below is merged into it.
- **Deployed and live** (Firebase project `garage-log-1d7b1`, Blaze plan): the Cloud Functions
  `bob`, `verifyPurchase`, `playNotifications` and `countMembers` in us-central1, plus the
  Firestore and Storage rules from `firebase/`.
- **App features done:**
  - Shared garages with Admin and Standard roles, and per-vehicle access.
  - Photos in Cloud Storage.
  - Bob, the maintenance assistant, running through the `bob` server function. Bob uses Claude
    Managed Agents, with a separate memory store per garage.
  - Garage Log Plus (Play Billing, allowance meter). Plus is **built but not switched on**.
  - Email sign-in, a sync file for OneDrive and similar apps, and Delete account.
  - A Report link under every Bob answer.
- **The Plus switch is off:** Firestore `config/billing.enforced` doesn't exist yet. Ethan's own
  garage is the "legacy" garage, so it keeps Bob and free Plus for good.
- **Web pages:** GitHub Pages serves `docs/`, so these are live:
  - https://forrtimer.github.io/garage-log-android/privacy/
  - https://forrtimer.github.io/garage-log-android/delete-account/
- **Anthropic spend limit:** set to $50 a month, with an email alert at $25.
- **Phones:**
  - Ethan's phone has the latest debug build.
  - **Jamie's phone does not yet.** It needs a backup, then an install.

## To-do list

1. **Jamie's phone:** back it up and install the current debug build when Ethan plugs it in.
2. **Play Console.** Ethan is waiting on Google to verify his developer identity. After that, follow
   `docs/plus-launch-steps.md` step 3 and `docs/play-store-listing.md`:
   - Create the app, build with `./gradlew bundleRelease`, and upload to internal testing.
   - Create the `plus` subscription with `monthly` and `yearly` base plans, each with a 7-day
     `trial` offer. **Prices aren't decided:** the launch doc says $4.99 and $44.99, the earlier
     plan said $3.99 and $34.99. Ask Ethan.
   - Invite the server's default compute service account with financial and order permissions.
     Turn on real-time notifications to topic `projects/garage-log-1d7b1/topics/play-billing`.
   - Add Ethan and Jamie as license testers.
   - **Play's app signing SHA-1** must be added to the Firebase Android app, or Google sign-in
     fails in copies installed from Play. Ethan will send it; it isn't secret.
   - Store listing, data safety, content rating and app access forms: the answers are in
     `docs/play-store-listing.md`.
   - Graphics: `play-assets/icon-512.png` and `play-assets/feature-1024x500.png` are committed.
     The six phone screenshots are local only (see "Copy by hand").
   - **Closed test:** 12 testers for 14 days before the app can go public. Start it early.
3. **Test before switching Plus on:**
   - A license-tester purchase in a test garage, not Ethan's.
   - Delete account with a throwaway account, on a real phone.
   - Email sign-in and the sync file on a real phone.
   - Tap Report once and check the email opens to createakapp@gmail.com.
4. **Check Bob's real cost per answer** in the Claude Console. The "about 20 diagnoses a month"
   allowance (`ALLOWANCE_CENTS` / `CENTS_PER_DIAGNOSIS` in `data/plus/PlusRepository.kt`) is an
   estimate. Adjust it, and the listing's wording, if the real numbers differ.
5. **Switch Plus on** only after step 3 works: Firestore `config/billing`, field `enforced`
   (boolean) = `true`.
6. **Optional cleanup:**
   - Upgrade `firebase-functions`; every deploy warns about it, and the upgrade has breaking
     changes.
   - Set up App Check.
   - Storage photos are never deleted when their records are.
   - Bob may have a memory note about the made-up sample F-150 from the screenshot diagnosis.

## New computer setup

### Install

- **Android Studio:** it brings the SDK, adb and the JDK at `Android Studio/jbr`.
- **Node.js 22**, then `npm install -g firebase-tools` and `firebase login`.
- **Git, and GitHub CLI** (`gh auth login`). The repo is `ForrTimer/garage-log-android`.
- **Claude in Chrome**, for console tasks.

### Get the code

```powershell
git clone https://github.com/ForrTimer/garage-log-android.git
```

Then in `functions/`, run `npm install`.

### Copy by hand from the old computer

These are gitignored on purpose, and **must not be committed**. Copy them into the same places in
the new clone. Use a USB drive or a private cloud folder, not GitHub.

| File | What it is | If it's lost |
|---|---|---|
| `garage-log-release.jks` | Release signing key | **Can never be replaced** once the app is on Play. Also keep a backup off both computers. |
| `keystore.properties` | Key path and passwords | Ethan can recreate it from his password manager (`keystore.properties.example` shows the format). |
| `app/google-services.json` | Firebase app config | Download again: Firebase console → Project settings → Your apps. |
| `functions/.env` | Bob's IDs and the legacy garage ID for the server | Hard to rebuild; copy it. |
| `managed-agents/ids.env` | The same Bob IDs, read by the Gradle build | Hard to rebuild; copy it. |
| `play-assets/screenshots/` | The six store screenshots (sample truck only) | They can be retaken (see `docs/play-store-listing.md`). |

Bob's Anthropic API key is **not** in any file. It's in Google Secret Manager
(`ANTHROPIC_API_KEY`), so nothing to copy.

Also worth copying, outside the repo, to keep: `AndroidStudioProjects/phone-backups/` (phone
app-data backups). The old `garage-log-android-delete` and `garage-log-android-signin` folders are
merged worktrees and can be left behind.

### Check it works

1. `./gradlew testDebugUnitTest assembleDebug` should pass.
2. `./gradlew signingReport`: the release SHA-1 must match the one already in Firebase. If it
   doesn't, the wrong `.jks` was copied.
3. `firebase projects:list` should show `garage-log-1d7b1`.

## Commands that worked on the old computer

The old computer was Windows with Git Bash. Paths may differ on the new one.

- **Gradle needs the JDK:** `export JAVA_HOME="/c/Program Files/Android/Android Studio/jbr"`, then
  `./gradlew …`.
- **Deploy:**

  ```
  firebase deploy --only functions,firestore:rules,storage --project garage-log-1d7b1 --non-interactive
  ```

  If firebase.cmd can't find node from Git Bash, run
  `node <npm-global>/node_modules/firebase-tools/lib/bin/firebase.js …` directly. If it asks to
  delete a function, answer **No**.
- **adb:** `$LOCALAPPDATA/Android/Sdk/platform-tools/adb.exe`. In Git Bash, set
  `MSYS2_ARG_CONV_EXCL='*'` for commands with device paths.
- **Back up a phone before installing.** Pipe the app's data out with run-as and tar it into
  `phone-backups/<date>/<serial>-app.tar`, then install:

  ```
  adb -s <serial> exec-out run-as com.garagelog.app tar -cf - -C /data/data/com.garagelog.app .
  adb -s <serial> install -r app/build/outputs/apk/debug/app-debug.apk
  ```

  Ethan's phone is a Pixel 10 Pro XL and Jamie's a Pixel 10 Pro; `adb devices` tells them apart.
- **Screenshots:** `uiautomator dump` with tap-by-text works for driving the app. Crop to
  1080 × 2160 (Play's 2:1 limit) with headless Chrome: see `play-assets/README.md`.
- **No Python** was installed. Use the Edit tool, sed or perl.

## Map of the docs

- `docs/plus-launch-steps.md`: the launch steps for Ethan, in order.
- `docs/play-store-listing.md`: store text, data safety answers and the other Play forms.
- `docs/account-deletion.md`: how Delete account works, and handling emailed deletion requests.
- `docs/sign-in-and-backup-options.md`: email sign-in and the sync file.
- `RELEASE_SIGNING.md`: the release key.
- `managed-agents/README.md`: Bob's agent and environment setup.
- Design doc "Garage Log: Play launch with free and paid tiers": a Claude artifact in Ethan's
  account (https://claude.ai/artifact/1K7j7kxRvXUPhNvbttwENp). It covers the tier split, costs and
  the build order.
