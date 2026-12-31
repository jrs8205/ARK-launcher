# ARK-Launcher

[![Latest release](https://img.shields.io/github/v/release/jrs8205/ARK-launcher?sort=semver)](https://github.com/jrs8205/ARK-launcher/releases/latest)
[![F-Droid](https://img.shields.io/f-droid/v/org.arkikeskus.launcher)](https://f-droid.org/packages/org.arkikeskus.launcher/)
[![Aptoide](https://img.shields.io/badge/dynamic/json?url=https%3A%2F%2Fws75.aptoide.com%2Fapi%2F7%2Fapp%2FgetMeta%3Fpackage_name%3Dorg.arkikeskus.launcher&query=%24.data.file.vername&label=Aptoide&prefix=v)](https://ark-launcher.en.aptoide.com/app)
[![APKPure](https://img.shields.io/badge/APKPure-available-blue)](https://apkpure.com/p/org.arkikeskus.launcher)
[![SourceForge](https://img.shields.io/badge/SourceForge-mirror-blue)](https://sourceforge.net/projects/ark-launcher/)
[![VirusTotal](https://img.shields.io/badge/VirusTotal-1.4.1%3A%200%20%2F%2067-brightgreen)](https://www.virustotal.com/gui/file/1b81ef96f50d0d2b79f81383cf69ea8b988dd2062dd036c78a68ad56113d34cc)
[![License: Apache-2.0](https://img.shields.io/github/license/jrs8205/ARK-launcher)](LICENSE)
[![Downloads](https://img.shields.io/github/downloads/jrs8205/ARK-launcher/total)](https://github.com/jrs8205/ARK-launcher/releases)
[![Built with Jetpack Compose](https://img.shields.io/badge/Built%20with-Jetpack%20Compose-4285F4)](https://developer.android.com/jetpack/compose)

A modern, lightweight Android home-screen launcher built entirely with **Jetpack Compose**.
It speaks **English, Finnish, German, Spanish, French, Polish, Portuguese, Russian, Sardinian, Swedish and Turkish**
(English is the fallback) and shares the visual identity of the
**Arkikeskus** app, but works as a standalone launcher for anyone.

> Status: early but daily-driven. Built from scratch on a current Kotlin/Compose stack.

📖 **New here?** The **[Wiki](https://github.com/jrs8205/ARK-launcher/wiki)** has the full user guide —
[setup](https://github.com/jrs8205/ARK-launcher/wiki/Getting-Started),
[features](https://github.com/jrs8205/ARK-launcher/wiki/Features),
[icon packs](https://github.com/jrs8205/ARK-launcher/wiki/Icon-Packs),
[backup](https://github.com/jrs8205/ARK-launcher/wiki/Backup-and-Restore) and a
[FAQ](https://github.com/jrs8205/ARK-launcher/wiki/FAQ).

## Screenshots

<p align="center">
  <img src="docs/screenshots/home.png" width="24%" alt="Home screen with a widget" />
  <img src="docs/screenshots/drawer.png" width="24%" alt="App drawer with search" />
  <img src="docs/screenshots/widgets.png" width="24%" alt="Widget picker with search" />
  <img src="docs/screenshots/settings.png" width="24%" alt="Settings" />
</p>

## Download

Download the latest signed APK from the
[**Releases**](https://github.com/jrs8205/ARK-launcher/releases/latest) page and open it on
your device to install. To update, install the newer APK from the same page (Settings ▸ About and feedback ▸
"Check for updates" opens it), or let Obtainium do it for you (below). Every release is also
mirrored on [**SourceForge**](https://sourceforge.net/projects/ark-launcher/).

Every release APK is checked on VirusTotal before it is published:
[**VirusTotal scan of 1.4.1**](https://www.virustotal.com/gui/file/1b81ef96f50d0d2b79f81383cf69ea8b988dd2062dd036c78a68ad56113d34cc)
(none of 67 engines flags it).

ARK-Launcher is also on [**F-Droid**](https://f-droid.org/packages/org.arkikeskus.launcher/).
F-Droid builds it from source and ships the same signed APK as GitHub, so you can switch between
them without reinstalling. New versions reach F-Droid a few days after GitHub.

Requires **Android 11 (API 30)** or newer.

**Registered with Google.** The package name and signing key are registered in Google's Android
Developer Console, so the app keeps installing as usual under Google's new [sideloading
rules](https://developer.android.com/developer-verification).

### Auto-updates with Obtainium

Prefer an app-store-style experience with automatic updates? Install
[**Obtainium**](https://github.com/ImranR98/Obtainium) and add this repository as an app source:

```
https://github.com/jrs8205/ARK-launcher
```

Obtainium watches the Releases page and updates the launcher for you.

## Feedback & questions

Questions, ideas, and general chat are all welcome in
[**GitHub Discussions**](https://github.com/jrs8205/ARK-launcher/discussions) or the
[**r/ArkLauncher**](https://www.reddit.com/r/ArkLauncher/) community — in English or Finnish; release
news goes out on the [**Telegram channel**](https://t.me/ARKLauncherUpdates) and on
[**Instagram**](https://www.instagram.com/jrs8205_developer/).
Found a bug? Please [open an issue](https://github.com/jrs8205/ARK-launcher/issues) instead.
Discussions, the channel, Reddit and Instagram are also linked in the app: **Settings ▸ About and feedback**.

## Features

- **Paged home screen** with free icon placement and smooth drag-and-drop — move icons within a
  page, across pages, and between the home grid and the dock. Drag an app from the drawer straight
  onto any page.
- **Dock** of favorite apps and folders (reorder, drag in/out; drop an app onto a dock app to make a folder),
  with an optional **app drawer button** at its start, middle or end, and the space above it and at its
  sides set to your liking (Settings ▸ Dock).
- **Profiles** — up to eight home screens of your own (Settings ▸ Profiles), each with its own pages, dock,
  widgets and folders, its own grid and look (base colour, font, icons, labels, the app drawer's background
  and picture) and its own desktop lock. A new profile starts empty or as a copy of the current one. Switch
  between them in Settings, from the **Profiles** row of the home screen's menu, or with a one-cell
  **Switch profile** widget on the home screen. A profile is a view of this launcher, not Android's work
  profile: gestures, notification settings, hidden apps and your own app names and icons are the same in
  every profile.
- **Swipe up from the dock** to open the app drawer, as from anywhere on the home screen.
- **App drawer with universal search** — one search box finds:
  - installed **apps**,
  - common **system settings** pages (type "wifi", "battery", …),
  - **contacts** (opt-in; gated by a setting + the `READ_CONTACTS` permission),
  - a **calculator / unit converter** (type `12*7` or `100 cm to in`).
  - plus an optional **apps card**: the **most used** or the **newly installed** apps, in one or two rows.
    With **Count apps opened elsewhere** (off by default; needs Android's usage access) an app opened
    from a notification, a widget or another app counts too.
  - The search field and the apps card can sit **at the bottom**, within reach of the thumb, and the
    search can **find hidden apps** by name when you ask it to. The drawer can **vibrate** as it opens,
    and the **keyboard can open with it**, ready for typing.
  - A **password for hidden apps** (off until you set one): typed into the search field it shows the
    hidden apps until the drawer closes. It keeps them from a glance; it is not a lock.
- **Home-screen widgets** — browse large previews, tap Add or drag a preview onto the home screen.
  Long-press and continue dragging to move a widget; hold at a screen edge to change pages.
  Resize handles show the footprint and respect the widget's size limits; compatible widgets can
  stretch to full width or be reconfigured. Collection widgets (e.g. chat lists) scroll in place.
  Built-in clock (with the next event, alarm and optional weather), battery and notification
  widgets adapt to their size and offer translucent or themed backgrounds in Settings ▸ Widgets.
- **Folders** on the home screen and inside the drawer: a tap opens a folder in a card by its icon, the same
  card in both places, with as many rows as fit; a home screen folder can open in the middle of the screen
  instead. On the home screen a pencil opens its editor, in the drawer a hold on the folder does. A drawer
  folder can be dragged to the home screen, where a copy of it is made. The apps of a folder can be sorted
  A–Z in its editor, on the home screen and in the drawer, and its **Add apps** list can hide the apps
  that are already on the home screen or in a folder.
- **Pinned shortcuts in the dock and in folders**: a web page pinned from the browser, a chat or any other
  pinned shortcut can be dragged into the dock as a tile of its own, into a folder on the home screen or in
  the dock, or onto another icon to make one. It starts from where it is, can be reordered and dragged
  out again; a hold on it offers its own icon and a name of its own, and inside a folder also
  **Remove from folder**.
- **Notification dots / badges** (via a notification-listener service; dot or Nova-style count).
- **People widget**: messages, missed calls and mail grouped by person as tiles, with optional
  batch delivery that holds others' messages in the launcher's widgets, badges and status bar until
  set times. Android notifications, sounds and pop-ups remain active; new messages from pinned
  people, missed calls and recognized one-time codes bypass the batch.
- **Page menu**: add a page to the left or right, set the home page, remove an empty page.
- **Material You themed icons** (monochrome, on supported Android versions), optionally for
  **every app** (apps without a themed icon get a silhouette of their own), and third-party
  **[icon packs](https://github.com/jrs8205/ARK-launcher/wiki/Icon-Packs)**.
- **Icon shapes**: circle, squircle, rounded square, square, teardrop, hexagon, octagon or flower for
  every app icon, or the phone's own shape. An old icon that has no layers of its own is enlarged to
  fill the shape (a free-form logo stands on a plate of it); an icon pack's icons keep theirs. Folder
  icons take the chosen shape too, on the home screen, in the dock and in the app drawer.
- Optional **themed status bar** with the clock, status indicators and notification icons.
- **Configurable gestures:** swipe up → app drawer, swipe down → notifications, a configurable
  **left-edge swipe** that launches an app of your choice, an opt-in **swipe up on a home folder**
  that opens the folder's first app, and per-icon **"Swipe up opens"** and **"Swipe down opens"**
  choices (Edit) that open another app from a home or dock icon. An **icon swipe distance** slider
  (100–1000 %) sets how far such a swipe must travel before it fires.
- **Customizable look** — a **font** for everything the launcher draws (six families Android ships),
  adjustable app-label **text size** and **colour** (a colour of your own, or **Automatic**, which follows
  the wallpaper: dark text on a light one, light text on a dark one, for the home screen's labels, page dots
  and the built-in battery, notification and People widgets; a new install starts with it), **one- or
  two-line labels** (per surface), icon size for home and dock and separately for the app drawer, dock and
  drawer opacity, an **app drawer background colour** or none at all (the text turns black or white to match, or takes a
  **label colour** of your own), a
  **picture of your own behind the app drawer** with a dim for legibility (the colour is off while it is set), an
  optional **wallpaper blur** behind the rising app drawer (Android 12+, with a
  strength slider; the home screen fades out under a see-through drawer so only the wallpaper shows), widget
  edges aligned with the icons, hiding home-screen apps from the drawer, grid columns, **folder
  columns**, page indicator, and more. App drawer folders can lead the list or sit among the apps
  A–Z.
- **One base colour for the whole launcher** — eight colours, **Classic** (the greys and the warm orange
  of the look before 1.1.0), **Black** for a look without colour, or **Chameleon**, which follows the
  wallpaper (Settings ▸ Appearance). Everything is coloured from it, in the light and the dark theme, with
  softer shapes, grouped lists and pill-shaped controls throughout.
- **Wallpaper scrolling** — the wallpaper moves with the home pages (Settings ▸ Home screen; on by
  default, can be turned off).
- **Private space** (Android 15 and later, as the default launcher) — once a private space is set up in
  Android's own settings, the app drawer has a **Private** tab right under the search field: unlock the
  space, start its apps, lock it again, with an Install tile and a shortcut to Android's settings for it.
  While it is unlocked the search finds its apps too (marked with a lock), and typing "private space"
  leads to the tab. With **hide when locked** (Android's own setting on Android 16, the launcher's on
  Android 15) a locked space has no tab and is opened through the search. Nothing about private apps is
  stored or backed up.
- **Settings that are easy to find** — a short main page of categories, each with a page of its own, and a
  search field that finds any setting by its name or description and opens its page at the row.
- **Glass layer over the wallpaper** — an optional frosted sheet behind the icons and the bars, from
  the top of the screen to the bottom, with a strength slider; the system bars' icons stay readable
  over it.
- **Folder settings on one page** (Settings ▸ Folders) — folder names on the home screen and in the app
  drawer, folder columns, the app drawer's own folders and their order, where a home screen folder opens (by
  its icon or in the middle of the screen), and what an open folder looks like: app names, icon size, row spacing, a
  background colour and opacity of your own (the text turns dark or light to match) and a **label colour**
  for the apps inside, chosen separately for the home screen's folders and the app drawer's.
- **Clock and weather widget look** — background colour and opacity, text size, and a weather icon
  that is standard, colourful or animated, in three sizes, with a moon by night. The temperature is in
  Fahrenheit where the region uses it. The date, the next alarm and the calendar events can each be
  switched off, and the date's format chosen: automatic, short or numbers.
- **Hide the system navigation bar** on the home screen and the app drawer (swipe up from the bottom
  edge to show it for a moment).
- **Screensaver** — ARK-Launcher can be chosen as Android's screensaver (Settings ▸ Display ▸ Screen
  saver) for a phone that is charging or docked: six styles (Glow, Minimal, Night, Ring, Gauges, Edge)
  with a large clock, the date, the next alarm, the battery's level and charging power, and the icons of
  unread notifications. The Screensaver page in the launcher's settings previews every style and holds
  its options: what is shown, an accent colour, dimming by hand or by night hours, a brightness of its
  own, burn-in protection, an optional start as soon as charging begins, and an optional notification
  when the battery is full.
- **Backup & restore** — export/import your layout and settings to a file (widgets included). A file holds
  one profile, the one in use; restoring it replaces that profile and removes the others, and asks first.
- **Double-tap to lock** — double-tap empty home-screen space to lock the screen (opt-in; uses a
  minimal accessibility service that reads nothing).
- **Lock desktop** — a toggle that prevents accidental moving, removing, or adding of items, in Settings and
  in the home screen's menu.
- **Pixel-style long-press menus** with app shortcuts and actions, plus an **empty-area menu**
  (home settings / wallpaper), all in one consistent visual style. The menu also opens with a hold on the
  page dots or on the launcher's own status bar, so it can be reached on a full page.
- Hide apps from the drawer, rename apps with custom labels, and a self-contained settings screen.

## Tech stack

- **Kotlin** + **Jetpack Compose** (Material 3), single-Activity.
- **Hilt** (DI), **Room** (layout persistence), **DataStore** (preferences), **Coil** (icons),
  **AppWidgetHost** (widgets).
- Multi-module architecture with `build-logic` convention plugins.
- JDK 21, AGP 9, Gradle 9.

## Build

You need **JDK 21** (the Android Studio JBR works well) and the Android SDK.

```bash
# Point the build at your SDK (or set sdk.dir in local.properties)
./gradlew :app:assembleDebug
```

Install on a connected device:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Set it as the default launcher from Android's Settings ▸ Apps ▸ Default apps ▸ Home app, or accept
the prompt the app shows.

Requirements: `minSdk 30`.

## Project layout

- `app` — the single Activity, manifest HOME intent filter, DI entry point, the AppWidgetHost.
- `core/*` — `model`, `data` (Room/DataStore/repositories + search providers + backup),
  `ui` (shared Compose components, popups, the expressive theme), `designsystem`, `launcher`.
- `feature/*` — `home` (workspace + dock + widgets), `appdrawer`, `settings`, `backup`, `screensaver`.

## Support development

If ARK-Launcher is useful to you, you can support its development:

- [GitHub Sponsors](https://github.com/sponsors/jrs8205) — monthly or one-time
- [Buy Me a Coffee](https://buymeacoffee.com/jrs8205) — no sign-up needed

## License

Licensed under the **Apache License, Version 2.0** — see [LICENSE](LICENSE).

This project adapts design/architecture patterns (re-implemented in Compose) from the
Android Open Source Project's **Launcher3** (also Apache-2.0); see [NOTICE](NOTICE) for attribution.

## Contributing

Issues and pull requests are welcome — for feature ideas, consider starting a
[Discussion](https://github.com/jrs8205/ARK-launcher/discussions) first. By contributing you agree
your contributions are licensed under the project's Apache-2.0 license.

**Translations welcome.** English and Finnish are maintained by the author; the other languages
have not been reviewed by native speakers yet, so corrections from native speakers are
especially appreciated — edit the `values-<lang>/strings.xml` files (one per module) and open a pull request.
