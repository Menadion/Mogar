<h1 align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/logo/mogar-dark.webp">
    <img src="docs/logo/mogar-light.webp" width="320" alt="Mogar">
  </picture>
</h1>

<p align="center">A small Android app that shows a family on one map.</p>

<p align="center">
  <a href="#quick-start">Quick start</a> ·
  <a href="SETUP.md">Setup</a> ·
  <a href="#privacy">Privacy</a> ·
  <a href="https://github.com/Menadion/Mogar/releases/latest">Download</a>
</p>

<p align="center">
  <a href="https://github.com/Menadion/Mogar/actions/workflows/tests.yml"><img src="https://github.com/Menadion/Mogar/actions/workflows/tests.yml/badge.svg" alt="Tests"></a>
  <a href="https://github.com/Menadion/Mogar/releases/latest"><img src="https://img.shields.io/github/v/release/Menadion/Mogar" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/Menadion/Mogar" alt="MIT License"></a>
  <img src="https://img.shields.io/badge/Android-8%2B-3ddc84" alt="Android 8 and up">
</p>

Everyone installs it from a file, joins a family with a six-letter code, and sees each other
as a dot on the map, with a name, when they were last seen, and their battery. It is built for
parents who are not phone people: one map, one switch, nothing to learn.

<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/map-dark.webp">
    <img src="docs/screenshots/map.webp" width="230" alt="The family map: three people as dots, with a Family strip along the bottom">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/person-card-dark.webp">
    <img src="docs/screenshots/person-card.webp" width="230" alt="One person's card: sharing, last seen, battery, and Call and Text buttons">
  </picture>
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="docs/screenshots/keep-running-dark.webp">
    <img src="docs/screenshots/keep-running.webp" width="230" alt="The Keep Mogar running screen, two settings to do once">
  </picture>
</p>

<p align="center"><sub>The people in these pictures are made up.</sub></p>

## Quick start

**Just use it.** Download `Mogar.apk` from the
[latest release](https://github.com/Menadion/Mogar/releases/latest), open it from the Files
app, and allow the install. Start a family or type a code someone gave you. The release
uses my Firebase project, see [Privacy](#privacy).

**Run your own.** Make a Firebase project, put its `google-services.json` in `app/`, then
`./gradlew assembleDebug`. The full steps are in [SETUP.md](SETUP.md).

## What it does

- **One family, one code.** Someone starts a family and gets a code. Everyone else types the
  code once. Whoever started the family can change the code, or remove someone, which changes it
  too. The old code stops working, and everyone still in the family stays in.
- **A dot per person.** Green while sharing, grey when someone switched sharing off, hollow
  when their phone has gone quiet for fifteen minutes. Tap a dot for last seen and battery.
- **Labelled places.** Pin Home, School or Work on the map with an icon, colour and reach radius,
  and get a notification when someone in the family arrives. Only the person who made a pin can
  change or delete it.
- **Sharing in the background.** Locations go up every five minutes, with a permanent
  notification so sharing is always visible. A phone restart brings it back on its own.
- **Keep Mogar running.** Xiaomi, Vivo and Samsung close background apps to save battery.
  A one-time screen walks through the settings that stop that, per brand.
- **Profiles.** A name and a small picture, shown on the dot. A phone number if you want,
  so the family can call or text you from your card.
- **Light and dark.**

## What it stores

Only what the map needs: a name, a family code, the latest location plus a rolling 8-hour trail
while sharing is on (older points drop automatically, and a stretch where sharing was off is marked
as a gap), battery, last seen, an optional picture shrunk to 128 pixels, an optional phone
number seen only by the family, any places you pin (name, icon, colour, coordinates, radius
and arrival switch), and how many location updates the phone sent on each of its last 14 days of
sharing. Sign-in is anonymous.
Nothing else, no emails. Data lives in a Firebase project: mine if you use the release APK, yours
if you build it yourself (see [Privacy](#privacy)).

## Privacy

The release APK uses a Firebase project I own, so I can technically read every family's data.
I don't look at locations. I read only the feedback people send from Settings, the settings-page
reports phones can opt in to, and how many location updates each family sends a day, to see how
much of the free Firebase plan Mogar uses. Families can't see each other.

Leaving a family in the app, or being removed from it, deletes your record and any places you
pinned from it: name, location and trail, picture, phone number. If you would rather not trust
any of this,
[build it yourself](#building-it-yourself) and the data is yours alone.

## Installing

There is no Play Store listing. Download `Mogar.apk` from the latest release, open it from
the Files app, and allow the install. Updates install over the old version and keep your
family and settings.

## Building it yourself

You need Android Studio and a Firebase project of your own. [SETUP.md](SETUP.md) walks through
it step by step: making the Firebase project, building a debug APK, and making a signing key
for a release build.

## License

Mogar's own code is under the [MIT License](LICENSE). What it builds on keeps its own licenses:

- The map tiles come from [OpenFreeMap](https://openfreemap.org), drawn with
  [MapLibre](https://maplibre.org), on
  [OpenStreetMap](https://www.openstreetmap.org/copyright) data.
- The font is [Figtree](https://github.com/erikdkennedy/figtree), bundled under the
  SIL Open Font License (`licenses/figtree-OFL.txt`).

## Status

Version 0.22.0. Kotlin and Jetpack Compose, Android 8 and up, 64-bit and 32-bit ARM.
