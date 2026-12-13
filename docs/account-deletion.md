# Account deletion (Google Play requirement)

Google Play requires every app that lets people create an account to offer account deletion in two
places: **inside the app**, and through a **web link** that works without the app. Garage Log now
has both. The app does the deleting itself. The web page explains the in-app steps and takes email
requests from people who no longer have the app.

## What the app does (Settings → Account → Delete account)

1. It reads which garages the person belongs to, and works out what happens to each one:
   - **Someone else's garage**: they're taken out of it. Entries they added stay, for the others.
   - **Their own garage, nobody else in it**: its online copy (vehicles, records, photos, open
     invites) is deleted.
   - **Their own garage, shared, with another admin**: that admin becomes the owner. If there's more
     than one other admin, the first one alphabetically becomes owner. The dialog names that person
     before anything happens.
   - **Their own garage, shared, with no other admin**: deletion is **blocked**. The dialog
     explains why (someone has to look after the garage) and what to do: in Settings → Members,
     make someone an admin, or remove the others. Removed people keep everything on their own phones.
2. The dialog lists what is deleted and what stays. Records on the phone stay, and so does a Drive
   backup or sync file. It also says a Plus subscription isn't cancelled by deleting the account.
3. On **Delete account** the person confirms it's them: Google's account picker for Google
   accounts, or their password for email-only accounts. This happens *before* anything is deleted.
   (Firebase only deletes an account after a recent sign-in. If it still answers
   `ERROR_REQUIRES_RECENT_LOGIN` at the end, the app asks once more and retries.)
4. It deletes, in order: their place in each garage (handing over or deleting garages as above),
   any invitation addressed to them, `users/{uid}/private/*`, `users/{uid}`, then the Firebase Auth
   user. Last, it revokes Google Drive access and signs out.
5. If something fails partway, the dialog stays open with the error. Every step is safe to repeat,
   so trying again finishes the job.

Code: `data/auth/AccountDeletionRules.kt` (the decisions, unit tested),
`data/cloud/AccountDeleter.kt` (the Firestore, Storage and Auth calls), and the dialog in
`ui/settings/AccountSection.kt`.

### Rules and functions changed (deploy these before release)

- `firebase/firestore.rules`: an owner may hand a garage to another admin (change `createdBy`). An
  owner may delete a garage nobody else is in, along with its records. A member doc may be deleted
  once its garage is gone. `users/{uid}/**` already allowed the owner to delete.
- `firebase/storage.rules`: that same owner may list and delete the garage's photos.
- `functions/billing.js` (`countMembers`): no longer recreates a deleted garage as an empty doc.

To deploy, from the repo folder in a terminal:

1. `firebase login` (only if you haven't already on this computer).
2. `firebase deploy --only firestore:rules,storage,functions:countMembers --project garage-log-1d7b1`

If `firebase.json` on your branch has no `firestore` entry yet (main has one), open
Firebase console → **Firestore Database** → **Rules**, paste the whole of
`firebase/firestore.rules`, and click **Publish**.

## The web deletion page

A ready page is in `docs/delete-account/index.html`. It explains the in-app steps, offers an email
request for people without the app, and lists what's deleted and what's kept. Play asks for that
list.

### 1. Put your support email in the page

1. Open `docs/delete-account/index.html`.
2. Replace `YOUR-SUPPORT-EMAIL` with the support address you'll list on the Play Store, then commit
   and push to `main`.

### 2. Publish it with GitHub Pages (free; the repo is already public)

1. On github.com, open the `garage-log-android` repository.
2. Click **Settings** (top bar of the repo), then **Pages** (left menu).
3. Under **Build and deployment** → **Source**, choose **Deploy from a branch**.
4. Under **Branch**, choose `main`, then folder `/docs`, and click **Save**.
5. Wait a minute or two, then refresh. GitHub shows the site address at the top of the page.
6. Open `https://forrtimer.github.io/garage-log-android/delete-account/` in your browser and check
   that the page loads. That's your **deletion URL**.

Note: this publishes everything in `docs/` as web pages. The repo is public, so nothing new
becomes visible, but it's worth knowing. If you'd rather not, put only the `delete-account` folder
in a separate small public repo and turn Pages on there.

### 3. Add the link in Play Console

1. Go to [play.google.com/console](https://play.google.com/console) and open **Garage Log**.
2. In the left menu, open **Policy and programs** → **App content** (on some accounts it's under
   **Monitor and improve** → **Policy and programs** → **App content**).
3. Find **Data safety** and click **Start** (or **Manage** if you've filled it in before).
4. Work through the questions until you reach **Account creation** / **Data deletion**:
   - "Does your app allow users to create an account?" → **Yes**, and choose
     **Username and password** and **OAuth** (Google sign-in).
   - "Delete account URL" → paste the deletion URL from step 2.6.
   - "Do you provide a way for users to request that some or all of their data is deleted, without
     requiring them to delete their account?" → **No**. (Garage Log keeps records on the phone, and
     they can be removed there anytime.)
5. In the **Data types** part of the same form, check that what you declare matches the page.
   Account info (name, email) is collected, and "Users can request that data be deleted" →
   **Yes**.
6. Click **Next** until **Save**, then go to **Publishing overview** and send the change for review.

### 4. When someone emails a deletion request

Only act on an email sent **from** the address on the account. If it comes from another address,
reply asking them to write from the account's address, or to use the app.

1. Firebase console → project **garage-log-1d7b1** → **Authentication** → **Users**. Search for
   the email and copy the **User UID**.
2. **Firestore Database** → **Data** → `users` → open the doc with that UID. Note the garage ids in
   `garageIds`.
3. For each garage id: open `garages` → that id → `members`.
   - If that's the only member, and `createdBy` on the garage is this UID: delete the garage doc
     (the ⋮ menu → **Delete document**, and tick to delete its subcollections too). Then in
     **Storage**, delete the folder `garages/<that id>`.
   - If the garage has other members and `createdBy` is this UID: edit `createdBy` to the UID of
     another member whose `role` is `admin`. If no other member is an admin, set one member's `role`
     to `admin` first. Then delete this UID's doc under `members`.
   - Otherwise just delete this UID's doc under `members`.
4. Delete `users/<UID>` (tick to delete subcollections, which covers `private`).
5. If there's a doc in `invites` named after their email, delete it.
6. Back in **Authentication** → **Users**, click the ⋮ on that user → **Delete account**.
7. Reply to say it's done, within 30 days of the request.

## Left as follow-ups

- **Plus records of a deleted garage.** `entitlements/{garageId}` and `garages/{g}/usage/*` are
  written only by Cloud Functions, so the app can't delete them. They hold purchase state and AI
  spend, not personal details. Keeping purchase records is allowed (and the page says so). A small
  function triggered when a garage is deleted could remove `usage` once it's no longer needed.
- **Server-side deletion.** Web requests are handled by hand (above). If they become common, a
  callable Cloud Function using the Admin SDK could do the same steps from a form.
