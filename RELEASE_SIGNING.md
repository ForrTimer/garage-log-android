# Release signing

Release builds are signed with Garage Log's own key when `keystore.properties` and the `.jks` it
names are in the repo root (both gitignored). Without them, release builds fall back to the debug
key, which is fine for testing but can't be published.

**Keep the key safe.** If the `.jks` file or its password is lost, an app published with it can
never be updated again; every user would have to uninstall and reinstall. Back up the `.jks` and the
password somewhere other than this computer (a password manager is ideal). Never commit either one;
the repo is public.

## One-time setup

1. From the repo root, create the key. `keytool` asks for a password (pick a strong one and save it
   in your password manager first) and for a name and organization, which can be anything:

   ```bash
   "/c/Program Files/Android/Android Studio/jbr/bin/keytool.exe" -genkeypair -v -keystore garage-log-release.jks -alias garage-log -keyalg RSA -keysize 4096 -validity 36500
   ```

2. Copy `keystore.properties.example` to `keystore.properties` and put the password in both
   `storePassword` and `keyPassword` (keytool uses the same one for both).
3. Back up `garage-log-release.jks` and the password.
4. Get the key's fingerprints:

   ```bash
   ./gradlew signingReport
   ```

   Under `Variant: release`, copy the SHA-1 and SHA-256.
5. Google sign-in only works for keys it knows. Every sign-in (Drive sync and the shared garage)
   goes through the Google Cloud project 279484013983: Firebase accepts that project's web client, and
   a package + SHA-1 can belong to only one project. So register the release SHA-1 there, not in
   Firebase: Google Auth Platform → Clients → Create client → Android, package `com.createak.garagelog`.
   Done for the current key on 2026-12-24. Play signs what it delivers with its own key, so that
   key's SHA-1 (Play Console, app signing page) needs a client too.

The Play app's id is `com.createak.garagelog`: `com.garagelog.app` was already taken on Play. Debug
builds keep `com.garagelog.app`, which has its own clients, so they update older installs and can sit
beside the Play version. `app/google-services.json` must list both ids.
