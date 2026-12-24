# Building Mogar yourself

Mogar needs a Firebase project to store the family map. The release APK uses mine; a build of
your own uses yours, and the data never touches mine. This page takes you from nothing to an
APK on your phone.

You need:

- [Android Studio](https://developer.android.com/studio). It brings the Android SDK and a JDK
  (Java 17), which is everything the build needs. Open this folder in it once, let it sync, and
  close it again if you like.
- A Google account, for Firebase. The free plan is enough for a family.

## 1. Make the Firebase project

In the [Firebase console](https://console.firebase.google.com):

1. **Add project.** Give it any name. You can turn Google Analytics off.
2. **Add the Android app.** On the project's home page click the Android icon. For the package
   name type exactly `io.github.menadion.magus`. Skip the nickname and the SHA-1 field.
3. **Download `google-services.json`** from the next screen and put it in the `app/` folder of
   this project, so the path is `app/google-services.json`. Skip the rest of the wizard. The
   file is git-ignored on purpose: it names your project, so keep it out of anything public.
4. **Turn on anonymous sign-in.** Build > Authentication > Get started > Sign-in method >
   Anonymous > Enable > Save. Mogar never asks anyone for an email or password; this is how a
   phone gets an identity.
5. **Create the database.** Build > Firestore Database > Create database. Pick a location near
   your family (it cannot be changed later) and start in production mode.
6. **Paste the rules.** In Firestore, open the Rules tab, replace everything with the contents
   of `firestore.rules` from this project, and Publish. The rules are what keep one family from
   reading another's. When you update Mogar later, paste them again before you install the new
   version: a newer app can need newer rules, and starting a family fails without them.

Skip `firebase.json` and `.firebaserc`: they point at my project and are only for deploying
rules from the command line, which you do not need.

## 2. Point updates at your own releases

Mogar checks GitHub once a day for a newer version. It checks mine. Find this line in
`gradle.properties`:

```properties
mogar.updateRepo=Menadion/Mogar
```

and change `Menadion/Mogar` to your own fork, or the app will offer my releases to your phone.
(Android would refuse to install mine over yours, since the signing keys differ, but the offer
is still wrong.) Leave it empty (`mogar.updateRepo=`) to switch update checks off.

## 3. Build a debug APK

This is the quickest way to see it running, and it needs no signing key. In a terminal in this
folder:

```
./gradlew assembleDebug
```

On Windows PowerShell use `.\gradlew assembleDebug`. The first run downloads a lot and takes a
few minutes. The APK lands at `app/build/outputs/apk/debug/app-debug.apk`. Copy it to the phone,
open it from the Files app and allow the install.

## 4. Build a release APK (optional)

A release build is smaller and faster, and it is what you hand to your family. It needs a
signing key: a file that proves every update comes from you. Android only installs an update
over an app signed with the same key, so **keep the key file safe and backed up**. Lose it and
everyone has to uninstall and start over.

**Make the key.** `keytool` comes with the JDK. In Android Studio's folder it is at
`jbr/bin/keytool` (on Windows usually `C:\Program Files\Android\Android Studio\jbr\bin\keytool.exe`).
Run it somewhere outside this project, so the key never lands in git:

```
keytool -genkeypair -keystore mogar-release.jks -keyalg RSA -keysize 2048 -validity 10000 -alias mogar
```

It asks for a password (use the same one for the key when it asks again, or press Enter to
reuse it) and some details about you, which can all be left blank. Afterwards `mogar-release.jks`
is your key.

**Tell the build where it is.** Make a file called `keystore.properties` in this project's
top folder (next to `build.gradle.kts`):

```
storeFile=C:/Users/you/keys/mogar-release.jks
storePassword=the password you chose
keyAlias=mogar
keyPassword=the password you chose
```

Use the full path to the key file with forward slashes, even on Windows. `keystore.properties`
is git-ignored. Once it exists, debug builds are signed with the same key too, so a debug build
and a release build can update each other.

**Build:**

```
./gradlew assembleRelease
```

The APK is at `app/build/outputs/apk/release/app-release.apk`.

## If it goes wrong

- **`google-services.json is missing`** in the build output: step 1.3. The file must be at
  `app/google-services.json`, not the top folder.
- **The app opens but cannot start or join a family:** anonymous sign-in or the rules are not
  set up. Check steps 1.4 and 1.6.
- **`Could not find keystore`:** the `storeFile` path in `keystore.properties` is wrong. Use the
  full path.
