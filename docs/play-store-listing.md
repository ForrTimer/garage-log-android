# Play Console: store listing, data safety and app content

Written December 12, 2026. Copy each part into Play Console when you reach it. Replace
`YOUR-SUPPORT-EMAIL` everywhere (here, `docs/privacy/index.html` and `docs/delete-account/index.html`)
with the support address you'll publish.

## Web links (needed first)

Turn on GitHub Pages for `main` → `/docs` (steps in `docs/account-deletion.md`, part 2). Then:

- **Privacy policy URL:** `https://forrtimer.github.io/garage-log-android/privacy/`
- **Delete account URL:** `https://forrtimer.github.io/garage-log-android/delete-account/`

Open both in a browser to check they load before pasting them in.

## Store listing (Grow users → Store presence → Main store listing)

**App name** (30 max): `Garage Log`

**Short description** (80 max):

> Track maintenance, fuel and repairs for every vehicle. Share a garage with family.

**Full description** (4,000 max):

> Garage Log keeps every vehicle's maintenance in one place: oil changes, tire rotations, repairs,
> fuel-ups and the problems you're still chasing.
>
> TRACK EVERYTHING
> • Service log with cost, parts, mileage and photos
> • Maintenance schedules by miles or months, with severe-duty intervals
> • Reminders when something is coming due
> • Fuel log with mileage per gallon
> • Issues list for problems you're tracking, from open to fixed
> • Home screen widget
>
> YOUR DATA, YOUR WAY
> • Works fully offline, no account needed
> • Back up and sync with your own Google Drive, or a sync file in OneDrive, Nextcloud or another
>   storage app
> • Export your records any time
>
> SHARE A GARAGE
> • Invite family to a shared garage (free for up to 3 people)
> • Choose which vehicles each person sees
> • Everyone's entries show who added them
>
> GARAGE LOG PLUS
> One subscription covers the whole garage, up to 10 members:
> • Bob, the maintenance assistant: describe a problem and Bob suggests likely causes, checks
>   your records, and finds how-to videos. Ask about any vehicle, or get schedule suggestions.
> • Photos shared with everyone in the garage
> • 7-day free trial
>
> Bob has a monthly allowance per garage, about 20 diagnoses a month, and resets on the 1st. Bob
> uses AI and can make mistakes: check safety-critical work against your manual or a mechanic.
>
> No ads. No tracking.

**Category:** Auto & Vehicles. **Tags:** maintenance, car, vehicle log.

**Contact email:** YOUR-SUPPORT-EMAIL. Website: optional (the GitHub Pages address works).

**Graphics you still need to make:**

- App icon, 512 × 512 PNG (export the launcher icon at that size).
- Feature graphic, 1024 × 500.
- At least 2 phone screenshots (4 to 8 is better): Home with a vehicle card, the service log, a
  schedule with something due, the Issues tab, Bob's diagnosis, and Settings → Shared garage.
  Claude can take these from the phone over adb if you want.

Before using "about 20 diagnoses", check it against real usage (design doc build step 1). Drop the
number if you change the allowance.

## Data safety (Policy and programs → App content → Data safety)

**Overview questions**

- Does your app collect or share any of the required user data types? **Yes**
- Is all of the user data collected by your app encrypted in transit? **Yes**
- Which of the following methods of account creation does your app support? **Username and
  password**, and **OAuth** (Google). Delete account URL: the one above.
- Do you provide a way for users to request that some or all of their data is deleted, without
  requiring them to delete their account? **No**

**Data types.** For each, Play asks: collected or shared, processed ephemerally, required or
optional, and why. "Shared" in Play's sense excludes service providers acting for you (Firebase,
Anthropic, Google Play), so nothing here is **shared**.

| Data type | Collected | Required? | Purposes |
|---|---|---|---|
| Personal info → **Name** | Yes | Optional (only when signed in) | App functionality, Account management |
| Personal info → **Email address** | Yes | Optional | App functionality, Account management |
| Personal info → **User IDs** | Yes | Optional | App functionality, Account management |
| Financial info → **Purchase history** | Yes | Optional | App functionality |
| Photos and videos → **Photos** | Yes | Optional (shared garage with Plus) | App functionality |
| Messages → **Other in-app messages** (questions to Bob) | Yes | Optional | App functionality |
| App activity → **Other user-generated content** (vehicles, service records, issues) | Yes | Optional | App functionality |

For every row: not processed ephemerally; users can request deletion (**Yes**).

Don't declare: location, contacts, device or other IDs, app activity like page views, crash logs
or diagnostics (the app has no analytics or crash reporting), web browsing, health, audio, files and
docs (the Drive backup goes to the user's own Drive folder, which the developer can't read, so it
isn't "collected"). If Play's guidance on a type reads differently when you get there, it's fine to
over-declare; under-declaring is what gets apps rejected.

The VIN is stored only on the phone and in shared garages. It's part of "Other user-generated
content", and it's never sent to Bob.

## Other App content forms

- **Privacy policy:** the URL above.
- **Ads:** No, the app doesn't contain ads.
- **App access:** "All or some functionality is restricted." Bob needs a shared garage with Plus.
  Give reviewers a test Google or email account that's a member of a garage with Plus (your own
  garage has Plus for good), and these steps: "Sign in, open Issues, tap an issue, tap Ask Bob."
  Make the test account with an email sign-in; don't use your own.
- **Content rating:** fill in the IARC questionnaire. Category: Utility/productivity. Answer No to
  violence, sexuality, language, drugs, gambling. Answer **Yes** to "users can interact or exchange
  content" (shared garages). AI: answer **Yes** to "generates content using AI".
- **Target audience:** 18 and over (it's for vehicle owners; this keeps the Families policy out of
  it).
- **News app:** No. **COVID-19:** No. **Data safety:** above. **Government app:** No.
- **Financial features:** No. **Health:** No.

## Still needed in the app before review

- **Report a Bob answer.** Google's AI-generated content policy requires a way to report or flag
  an AI answer from inside the app. The app doesn't have one yet (design doc step 9). A "Report this
  answer" menu item that opens an email to YOUR-SUPPORT-EMAIL with the answer attached would do.
