# BookPlayer

An Android audiobook player for MP3 and M4B files stored on your phone. It has no ads or accounts.

## Features

- **Background playback** with lock-screen, notification and headset controls
- **Resume where you left off**, saved separately for each book
- **Chapters** from M4B chapter markers, or one chapter per file for books split into several files
- **Bookmarks** with optional notes
- **Inactivity sleep timer** (5–60 minutes) that fades out and stops when you've stopped interacting. Touching the app, using the playback controls or moving the phone resets it, and the movement sensitivity is adjustable from 1 to 9
- **Two skip lengths**: 30 seconds, plus a longer one you can set from 1 to 60 minutes
- **Playback speed** from 0.75× to 3×
- **Library search** by title or author, with `*` and `?` wildcards
- **Finished marks**, set by hand or automatically at the end of a book
- **Cover art** from the audio file, or from an image in the book's folder

## Install

You need Android 8.0 or newer.

1. Download the APK from the [latest release](https://github.com/RHattingh/Audio-Book-Player/releases/latest).
2. Open it on your phone and allow installs from that app when Android asks.
3. Open BookPlayer and choose the folder that holds your audiobooks.

To update, install the newer APK over the old one. Uninstalling first deletes your progress and bookmarks.

## Organising your audiobooks

| In your audiobook folder | Shown as |
|---|---|
| A sub-folder of MP3 files | One book, with files in natural order (2 before 10) |
| A sub-folder of M4B/M4A files | Grouped into books by album tag; untagged files form one book |
| Audio files directly in the folder | Grouped by album tag; each untagged file is its own book |

Embedded cover art is used first, then an image in the book's sub-folder, preferably `cover.jpg` or `folder.jpg`.

## Build from source

1. Clone this repository and open it in a recent version of Android Studio.
2. Let Gradle sync, and install the Android SDK platform if asked.
3. Connect a phone with USB debugging enabled, or start an emulator, and press **Run**.

The app is written in Kotlin with Jetpack Compose, Media3 (ExoPlayer), Room and Coil.

## Known limitations

- Chapter markers embedded inside MP3 files are not read.
- Progress and bookmarks are stored on the phone and are not synced between devices.
