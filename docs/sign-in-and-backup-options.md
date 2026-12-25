# Sign-in and backup options beyond Google

Last checked December 2026. Garage Log's users are car owners on Android phones. Nearly all of them
already have a Google account, but some don't want to use it (a work account, privacy, a shared
family phone), and some keep their files in OneDrive or another storage service instead of Google
Drive.

## Short answer

| Option | Offer it? | Cost | Setup | Why |
|---|---|---|---|---|
| **Google** (today) | Keep | Free | Done | Most Android users have one, and it's one tap. |
| **Email + password** (Firebase Auth) | **Yes, built** | Free | One switch in the Firebase console | Works for everyone, needs no other company, and Firebase supports it natively, including linking it to Google on the same account. |
| Email link (no password) | Not now | Free | Firebase Hosting domain, app links, extra code | Since Firebase Dynamic Links shut down (Aug 2025), it needs Hosting and verified app links. Passwords plus the phone's password manager are simpler and work offline-first. |
| Phone number (SMS code) | No | Charged per text on Blaze | Play Integrity, abuse limits | Every sign-in costs money, SIM-swap risk, and car owners don't expect it. |
| Sign in with Apple | No | Apple Developer Program, $99/yr | Apple and Firebase setup | Hardly any Android users would choose it, and Google Play doesn't require it (that's an App Store rule). |
| Microsoft account | Later, if people ask | Free | Free Azure app registration ([steps below](#later-adding-microsoft-sign-in)) | Firebase supports it natively, but it needs a Microsoft developer registration in your name. Email covers these people today. |
| **Google Drive backup** (today) | Keep, unchanged | Free | Done | Records and photos, automatic. |
| **Sync file in any storage app** (OneDrive, Proton Drive, Nextcloud, the phone…) | **Yes, built** | Free | **None** | Uses Android's own file picker: the storage app does the uploading, so no developer accounts or SDKs. Two phones pointed at the same file stay in sync. Records only, no photos. |
| Native OneDrive / Dropbox connection | Not now | Free | A developer app registration with each company, in your name, and review | The sync file already reaches OneDrive. Dropbox's app may not offer itself in the save dialog on every phone; those people can use Export and share the file to Dropbox. |
| Manual export / import file | Keep (exists) | Free | Done | The backup that always works, and the way to move data without any account. |

## What's built (branch `feature/more-sign-in-and-backup`)

**Settings → Account** and **Settings → Backup and sync** are separate cards.

- **Account**: Sign in with Google (as before, it also turns on Drive backup), or **Sign in with
  email**: create an account (name, email, password), sign in, or Forgot password. New email
  accounts get a "confirm your email" link. A Google account can **add a password**, and an email
  account gets Google added when it connects Google Drive.
- **Backup and sync**: a button each for Google Drive (signs in; disconnects without signing out),
  OneDrive and **Another place**. The last two use the phone's file picker: *Start a new backup*
  creates `garage-log-sync.json` wherever you choose; *Choose an existing backup* picks the same
  file on another phone.

**One person, one account.** While someone is signed in, any new sign-in method is *linked* to their
Firebase account, never signed in on its own, so the shared garage always sees one user:

- Signed in with email, then Connect Google Drive → Google is linked to the email account. If that
  Google account already has its own Garage Log account, the app keeps the email account, says so,
  and still connects Drive (Drive belongs to the phone, not the account).
- Signed in with Google, then Add a password → a password is linked to the same account.
- Signed out, trying to create an email account for an address that already signed up with Google
  → "There's already a Garage Log account for that email. Sign in instead…", never a second account.
- Firebase's own "one account per email" setting (on by default) backs this up on the server.

**Shared garages need a confirmed email.** Invitations are found by email address, so without this,
anyone could create a password account with someone else's email and pick up their invite. The app
asks an email account to confirm first, and `firebase/firestore.rules` now only trusts an email the
token says is verified (Google emails always are). **The rules need deploying** (step 3 below).

**Drive is unchanged** in what it stores and where. Its snapshot code now sits behind a small
`SnapshotStore` interface (`data/sync/SnapshotStore.kt`, next to `DriveApiClient`) shared with the
sync file. One deliberate difference: if downloading the Drive snapshot fails, the sync now stops
with an error, where before it treated the snapshot as empty and wrote over it.

The sync file refuses any file that isn't a Garage Log sync file (for example a manual export picked
by mistake), so sync can never overwrite it.

## What you need to do (numbered, in order)

### 1. Turn on email sign-in in Firebase (2 minutes, required)

Until you do this, the email buttons show "Email sign-in isn't switched on for Garage Log yet."

1. Open <https://console.firebase.google.com> and sign in with the Google account that owns Garage Log.
2. Click the **garage-log-1d7b1** project.
3. In the left menu, click **Build**, then **Authentication**. (Or search "Authentication" at the top.)
4. Click the **Sign-in method** tab near the top.
5. Click **Add new provider**, then **Email/Password**.
6. Turn on the first switch, **Email/Password**. Leave the second one, **Email link (passwordless sign-in)**, off.
7. Click **Save**. The list should now show Google and Email/Password, both *Enabled*.

### 2. Check two Authentication settings (1 minute)

Still in **Authentication**, click the **Settings** tab.

1. Click **User account linking**. Make sure **Link accounts that use the same email** is selected
   (it's the default). Don't switch it to "Create multiple accounts".
2. Click **User actions**. Leave **Email enumeration protection** ticked (the default). It stops
   strangers from checking which emails have accounts. The app's messages already allow for it.

Optional, makes the emails look trustworthy:

3. Click the **gear icon** next to *Project Overview* (top left) → **Project settings** → **General**.
   Set **Public-facing name** to `Garage Log` and pick a **Support email**. That's the name people
   see in the confirm-email and reset-password emails.
4. Back in **Authentication**, click the **Templates** tab. For *Email address verification* and
   *Password reset*, click the pencil icon and check the sender name reads Garage Log. The emails
   come from `noreply@garage-log-1d7b1.firebaseapp.com`; that's normal (a custom domain is possible
   later but not needed).

### 3. Publish the updated Firestore rules (2 minutes, required before release)

The rules now ignore unconfirmed emails when matching invitations. Do this **after** the branch is
merged, so the rules match the app.

Easiest, from the Firebase console:

1. In the Firebase console, left menu: **Build** → **Firestore Database** → **Rules** tab.
2. Open `firebase/firestore.rules` from the repo in a text editor, select all, copy.
3. In the console, select all the old rules, paste the new ones over them, and click **Publish**.

Or, if the Firebase CLI is installed, from the repo folder in PowerShell:

```powershell
firebase deploy --only firestore:rules --project garage-log-1d7b1
```

### 4. Google Play Console (before the release that ships this)

1. **Data safety form** (Play Console → your app → **Policy and programs** → **App content** →
   **Data safety**): under *Personal info*, make sure **Email address** and **Name** are declared
   as *collected* for *Account management* (Google sign-in already collects these, so this may
   already be ticked), and that data can be deleted on request.
2. **Account deletion**: Play requires an app that lets people create an account to let them delete
   it, both in the app and through a web link you enter in the Play Console (**App content** →
   **Data deletion**). This applied to Google sign-in already; email sign-up makes it more obvious.
   Garage Log doesn't have a Delete account button yet; that's a separate piece of work (it has to
   decide what happens to a shared garage the person owns).

### 5. Try it on a phone (10 minutes)

1. Install the debug build. Settings → **Use email and password** → **New here? Create an account**,
   using an email you can open. Check the confirm email arrives (look in spam too), tap the link,
   then tap **I've confirmed it** in the app.
2. Under Backup and sync, tap **Google Drive** and pick a Google account. The Account part should now say
   "Signs in with email & password and Google".
3. Sign out, then sign in with **Sign in with Google** using that same Google account. It should
   show the same account (same name, both sign-in methods), not a new one.
4. Under Backup and sync, tap **OneDrive** (or **Another place**), then **Start a new backup**, and save.
   Add a log entry, tap **Sync now**, and check the file's date changed in that app.
5. Shared garage: with the email account, set up or join a garage. It should work after the email is
   confirmed, and ask you to confirm first if it isn't.

## Later: adding Microsoft sign-in

Only worth it if users ask. Firebase supports it with no extra SDK (`OAuthProvider("microsoft.com")`),
but you need a free Microsoft registration:

1. Go to <https://entra.microsoft.com>, sign in with any Microsoft account, then **Applications** →
   **App registrations** → **New registration**.
2. Name: `Garage Log`. Supported account types: **Accounts in any organizational directory and
   personal Microsoft accounts**.
3. Redirect URI: platform **Web**, value `https://garage-log-1d7b1.firebaseapp.com/__/auth/handler`. Click **Register**.
4. Copy the **Application (client) ID** from the Overview page.
5. **Certificates & secrets** → **New client secret** → copy the secret's **Value** right away
   (it's shown once). Never put it in the repo.
6. Firebase console → **Authentication** → **Sign-in method** → **Add new provider** → **Microsoft**:
   paste the client ID and secret, **Save**.
7. Then the app needs a "Sign in with Microsoft" button calling
   `FirebaseAuth.startActivityForSignInWithProvider` (or `linkWithProvider` when already signed in),
   plus its linking messages. About an afternoon of work.

## Later: a native OneDrive or Dropbox connection

The sync file already reaches OneDrive. A native connection would add photos and a smoother setup,
but each needs a developer registration in your name and the companies' review:

- **OneDrive**: the same Entra app registration as above, adding the *Mobile and desktop
  applications* platform with the app's package signature, and the `Files.ReadWrite.AppFolder`
  permission. Then a Microsoft Graph client implementing `SnapshotStore` plus photo upload.
- **Dropbox**: <https://www.dropbox.com/developers/apps> → **Create app** → *Scoped access* → *App
  folder* → name it → copy the **App key**. Permissions tab: `files.content.write`,
  `files.content.read`. Past a small number of users, the app needs Dropbox's production review.

## Sources

- Firebase: email link sign-in after Dynamic Links: <https://firebase.google.com/docs/auth/android/email-link-migration>
- Firebase pricing (phone auth is billed per SMS): <https://firebase.google.com/pricing>
- Android Storage Access Framework: <https://developer.android.com/training/data-storage/shared/documents-files>
