# Garage Log Plus: the steps left for you

Written December 4, 2026. The code for Plus is done and committed. Nothing below changes anything for
you or Jamie until step 6, when you switch Plus on. Do the steps in order. Each says how long it takes
and how to tell it worked.

Already done for you:

- Email/Password sign-in is switched on in Firebase (for the email sign-in branch, not merged yet).
- The release key's SHA-1 is added to the Firebase app, so release builds can sign in with Google.
- The Google Play Android Developer API is enabled in the Google Cloud project.
- `functions/.env` names your garage as the "legacy" garage, so after deploying, your garage keeps
  Bob's current memory and gets Plus free, for good.
- The live Firestore and Storage rules were checked: they match the repo, so deploying overwrites
  nothing someone changed in the console.

## 1. Deploy the server (5 minutes)

Open PowerShell in the project folder (`C:\Users\forre\AndroidStudioProjects\garage-log-android`) and run:

```powershell
firebase deploy --only functions,firestore:rules,storage --project garage-log-1d7b1
```

It uploads the new Bob server, the purchase checker, the Play notification listener and the member
counter, and the new security rules. Plus is still off, so every garage behaves as it does today.

It worked if the last line says **Deploy complete!** Then open Garage Log on your phone and ask Bob
something: it should answer as before.

If it asks "Would you like to proceed with deletion?" answer **N**: no function should be deleted.

## 2. Spend limit on the Anthropic account (5 minutes)

Bob's key is already stored in Google Secret Manager. What's missing is a ceiling on spend.

1. Go to <https://platform.claude.com> and sign in with the account Bob's key belongs to.
2. Open **Settings**, then **Limits** (on some accounts it's under **Billing**).
3. Set a **monthly spend limit**. $50 is plenty for closed testing: each Plus garage can use at most
   about $3.50 a month.
4. Add an **email alert** at about $25.

A separate "production" workspace is optional. Bob's agent and memory belong to the current
workspace, so moving means setting Bob up again there. Skip it until real customers arrive.

## 3. Google Play Console: the app and the subscription (45 minutes)

You need a Google Play developer account ($25 once, at <https://play.google.com/console>). New
personal accounts must run a **closed test with at least 12 testers for 14 days** before they can
publish to everyone. Start that clock early.

**3a. Create the app.** In Play Console, click **Create app**. Name: Garage Log. App, Free. Accept
the declarations.

**3b. Upload a build to internal testing.** Play only lets you create a subscription after a build
with billing in it is uploaded. In PowerShell, in the project folder:

```powershell
./gradlew bundleRelease
```

Then in Play Console: **Test and release → Testing → Internal testing → Create new release**. Upload
`app\build\outputs\bundle\release\app-release.aab`. Accept **Play App Signing** when asked. Add
yourself and Jamie as testers (an email list), then **Save** and **Roll out**.

**3c. Create the subscription.** **Monetize with Play → Products → Subscriptions → Create subscription**.

- Product ID: `plus` (exactly this; the app looks for it)
- Name: Garage Log Plus
- Click **Add base plan**: ID `monthly`, Auto-renewing, billing period 1 month, price **$4.99**
  (let Play fill in other countries). **Activate**.
- **Add base plan** again: ID `yearly`, Auto-renewing, 1 year, price **$44.99**. **Activate**.
- On each base plan, **Add offer**: ID `trial`, eligibility **New customer acquisition**, one
  phase: **Free trial, 7 days**. **Activate**.

**3d. Let the server read purchases.** **Users and permissions → Invite new users**. Email: the
project's **Default compute service account**, which ends in `-compute@developer.gserviceaccount.com`
(find it in Google Cloud console → **IAM & Admin → Service accounts**, or ask Claude for it). Under
**App permissions** add Garage Log, and tick **View financial data** and **Manage orders and
subscriptions**. **Invite user**. It can take up to a day before purchase checks pass.

**3e. Real-time notifications.** **Monetize with Play → Monetization setup**. Under **Real-time
developer notifications**, Topic name: `projects/garage-log-1d7b1/topics/play-billing`. Tick
**Subscriptions, voided purchases and all one-time products**. **Save**.

Before that will save, Google's notifier needs permission to post to the topic (step 1 created it).
Tell Claude "give Play permission on the play-billing topic" and it can do it in the Cloud console, or:
Google Cloud console → **Pub/Sub → Topics → play-billing → Permissions → Add principal**:
`google-play-developer-notifications@system.gserviceaccount.com`, role **Pub/Sub Publisher**. Then
click **Send test notification** in Play Console.

**3f. License testers.** **Settings → License testing**: add your and Jamie's Gmail addresses.
Testers' purchases are free, and renewals happen every few minutes, so you can watch a whole
subscription cycle in an hour.

**3g. Play's signing key.** **Test and release → Setup → App signing**. Copy the **App signing key
certificate SHA-1** and give it to Claude (it isn't secret) to add in Firebase. Without it, Google
sign-in fails in copies installed from Play.

## 4. Try a purchase (15 minutes)

Plus can be bought before it's switched on, so you can test safely.

1. Install the internal-testing build from the Play link on your phone (signed in as a license tester).
2. Make a test garage (Settings → Shared garage) with a second account, or ask Claude to set
   `BOB_LEGACY_GARAGE_ID` aside for an hour. Your own garage already has free Plus.
3. In that garage: Settings → Bob and Garage Log Plus → **Start Plus**. Pick the test card that
   always approves.
4. In the Firebase console → Firestore → `entitlements` → that garage's ID: `state` should read
   `SUBSCRIPTION_STATE_ACTIVE`.

## 5. Privacy policy and the store listing (1 to 2 hours)

The design doc's step 9 lists what Play wants: a privacy policy naming Anthropic, Firebase and Google
Drive, the data safety form, a way to report a Bob answer, and a listing that says Bob has a monthly
allowance. Ask Claude to draft each one.

## 6. Switch Plus on (1 minute, only after steps 1 to 4 work)

Firebase console → **Firestore** → **Start collection**. Collection ID `config`, Document ID
`billing`, field `enforced`, type **boolean**, value **true**. **Save**.

From then on, garages without Plus lose Bob and shared photos (their photos stay on their phones and
in Drive), and a free garage can have at most 3 members. Your garage isn't affected. To undo, set
`enforced` to **false**.

## Separately: email sign-in and the sync file

Your request for more than Google sign-in and Google Drive is built on the branch
`feature/more-sign-in-and-backup`: email-and-password accounts, plus a sync file that works with
OneDrive, Proton Drive, Nextcloud or the phone itself. `docs/sign-in-and-backup-options.md` on that
branch explains the choices (Apple and Microsoft sign-in are left out for now, with reasons). It
isn't merged into `main` yet. Say "merge the sign-in branch" when you want it, and Claude will merge
it, rerun the tests and deploy its one-line rules change.
