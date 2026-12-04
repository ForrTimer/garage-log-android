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
5. Google sign-in only works for keys it knows. In the Firebase console: Project settings → Your
   apps → com.garagelog.app → Add fingerprint, for both. Drive sync signs in through the older
   Google Cloud project (279484013983); a release build there needs its own Android OAuth client
   with the release SHA-1 (APIs & Services → Credentials → Create credentials → OAuth client ID →
   Android).
