# Baseline

An Android app that films tennis from behind the baseline, saves only the points, and reports what to work on.

Everything runs on the phone; nothing is uploaded. This is an early version: it has been tested on recorded sessions and an emulator,
and not yet on a real court.

- [`app/`](app): the Android app (Kotlin, Compose)
- [`engine/`](engine): the Python scripts used to work out and check the method
- [`CONTRIBUTING.md`](CONTRIBUTING.md): how to help, and good places to start

## How it saves space

The camera is encoded into a 12 second memory buffer. `PlayDetector` listens for ball hits and watches for swings.
When a point starts, the clip is written from 2.5 seconds before the first hit. Footage between points is dropped from
memory and never reaches storage.

| Setting | Picture | Per minute of play |
|---|---|---|
| Space saver | 540p | 9 MB |
| Normal | 720p | 27 MB |
| HD | 1080p | 68 MB |

## Build and test

You need JDK 17 and the Android SDK (API 36).

    cd app
    ./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew testDebugUnitTest    # replays real sessions through the detector

The tests use ball-hit times and body positions taken from three recordings, with no footage. On the parts labelled by eye, the detector
kept 94% of play and skipped 75% of dead time.

Debug builds accept `--ez simulateHits true` when launched with `adb shell am start`, which fakes a rally so saving can be tested without a court.

## Known limits

- Leaving the app ends the recording. Points already saved are kept.
- Clips can't be shared or exported yet.
- One camera behind the baseline. Only the near player is measured, so tap the end button when you change ends.
- It cannot see whether a ball landed in, or judge grip and spin. "Missed first serve" means a second serve followed.
- Some time between points is still kept, mostly ball bouncing before a serve.

## Licence

[MIT](LICENSE). The app depends on Google ML Kit, and two of the desktop scripts on Ultralytics YOLO (AGPL-3.0); those keep their own terms.
