---
title: Settings
nav_order: 9
description: "Every setting in own.audio Music for Android and what it does."
---

# Settings
{: .no_toc }

Open Settings with the gear at the top right of **Home**. It is a full page; the back arrow, or
Android's back gesture, closes it.

1. TOC
{:toc}

![Settings](images/settings.png){: width="300"}

## Servers

Your servers, the selected one marked. Tap one for [its page](servers.md), swipe it or touch and
hold it to **Remove** it, or **Add a Server**. See
[Getting started](getting-started.md#several-servers).

## Add Music

With an own.audio server selected, **Add Music** under the servers shows how to get music onto
it: from this device, or from a computer on the web app. See
[Adding your music](getting-started.md#adding-your-music-ownaudio).

## Downloads and offline

| Setting | What it does | Default |
|---|---|---|
| **Downloads** | Shows how much space downloads take; opens the downloads list. | |
| **Offline Mode** | Shows and plays only what is on this device, as the app does on its own with no network. Saves mobile data. | Off |
| **Download on Wi-Fi Only** | Downloads wait for Wi-Fi instead of using mobile data. | On |
| **Keep at Most** | The most space downloads may take: 1, 2, 5, 10, 20 or 50 GB. Over the limit, the songs not played for longest go first, never the one playing. | No Limit |
| **Whole Library When Offline** | Offline screens list everything on the server, from a copy of its catalog kept on the phone; what isn't downloaded is grayed out. | Off |

More in [Downloads and offline](downloads.md).

## Streaming

| Setting | What it does | Default |
|---|---|---|
| **On Mobile Data** | **Original**, **Saver** (a smaller MP3 from the server as each song plays) or **Downloaded Only**. | Saver |
| **Saver Quality** | 320, 192 or 128 kbps. Shown with Saver chosen. | 192 kbps |

Servers that can't make a smaller stream send the original. With Android's Data Saver on,
streams are kept at 128 kbps. Wi-Fi and downloads always get the original file.

## Playback

| Setting | What it does | Default |
|---|---|---|
| **Crossfade** | Songs fade into each other near the end. Off, they play back to back with no gap. | Off |
| **Fade** | How long the crossfade lasts, 1 to 12 seconds. Shown with Crossfade on. | 4 s |
| **Volume Leveling** | **Off**, **Same for Every Song** or **Same for Every Album**, from the ReplayGain values in your files (on Jellyfin, its measured loudness). | Same for Every Song |
| **Equalizer** | Opens the six-band equalizer; shows the preset in use, **Custom** or **Off**. | Off |

Crossfade and the equalizer are also in the player's tools row. See [The player](player.md).

## Accent Color

The color of buttons, links and what's playing: **App Color** (the app's pink, the default) or
one of the other colors. The icon and the widgets keep the app's color.

## Report Plays to the Server

| Setting | What it does | Default |
|---|---|---|
| **Report Plays to the Server** | Tells the server what's playing and counts plays. | On |

On Subsonic servers a play counts once you've heard half a song or four minutes; Jellyfin counts
by its own rules. An own.audio server gets every song you listen to for more than a few seconds,
with how much of it you heard and whether you played it to the end, skipped it, stopped or
started something else, and suits its smart playlists to your taste: songs you skip early come
up less. Plays made offline are sent later. The server can pass them on to Last.fm or
ListenBrainz, if it is set up to.

## Language

**System** (the phone's language), **English** or **Čeština**.

## About

- **Version**: the app's version.
- **Source Code and Licence**: the app's code on GitHub.
- **Privacy**: the privacy policy.
- **Licences**: software and pictures by others that the app uses, under their licences.
- **Logs**: what the app wrote to its log. See [Troubleshooting](troubleshooting.md#sharing-the-log).
