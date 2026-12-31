# Baseline

An Android app that films tennis from behind the baseline, saves only the points, and reports what to work on.

Everything runs on the phone; nothing is uploaded unless you share a video yourself. This is an early version. The first one was used for
45 minutes of matches on an indoor court, and this one fixes what went wrong there. The changes to filming still need a session on court.

## What it does

- Films with the widest lens the phone has, keeps focus and brightness set for the court, and rests the screen while you play.
- Saves each point as a video inside the app. Name a session, search for it by name or date, and watch all points or a highlights reel.
- Shares or saves any point, or the highlights, when you ask. Nothing goes to the gallery by itself.
- Keeps score with one tap a point, on the screen, the volume keys or a Bluetooth camera remote. Points can also be marked afterwards.
- Measures your strokes from the saved points and suggests what to work on, with half speed examples.

- [`app/`](app): the Android app (Kotlin, Compose)
- [`engine/`](engine): the Python scripts used to work out and check the method
- [`CONTRIBUTING.md`](CONTRIBUTING.md): how to help, and good places to start

## How it saves space

The camera is encoded into a 12 second memory buffer. `PlayDetector` listens for ball hits and watches for swings.
When a point starts, the clip is written from 2.5 seconds before the first hit. It goes on through soft touches and running, and ends
2.5 seconds after the last sign of play, once six quiet seconds have passed. Footage between points is dropped from
memory and never reaches storage.

| Setting | Picture | Per minute of play | At 60 frames a second |
|---|---|---|---|
| Space saver | 720p | 9 MB | 12 MB |
| Normal | 720p | 27 MB | 33 MB |
| HD | 1080p | 68 MB | 85 MB |

"Smooth motion" records 60 frames a second where the camera can. It starts on for Normal and HD and off for Space saver, and each setting
remembers your choice.

## Build and test

You need JDK 17 and the Android SDK (API 36).

    cd app
    ./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
    ./gradlew testDebugUnitTest    # replays real sessions through the detector

The tests use ball-hit times and body positions taken from three recordings, with no footage. On the parts labelled by eye, the detector
kept 96% of play, skipped 70% of dead time and cut no point in two.

Debug builds accept `--ez simulateHits true` when launched with `adb shell am start`, which fakes a rally so saving can be tested without a court.

## Known limits

- Leaving the app ends the recording. Points already saved are kept, and so is everything if the phone dies, except the point being played.
- Filming uses a lot of power: about a third of a full charge an hour on a Galaxy S25 with the first version. At 5% the app stops and saves.
- One camera behind the baseline. Only the near player is measured, so after changing ends the strokes are your opponent's.
- It cannot see whether a ball landed in, so it cannot keep score by itself. It does not judge grip or spin. "Missed first serve" means a second serve followed.
- A soft shot at the far end that the microphone does not hear can still end a point early.
- Uninstalling the app deletes its videos unless you choose to keep its data. Save the ones you want first.
- Some time between points is still kept, mostly ball bouncing before a serve.

## Licence

[MIT](LICENSE). The app depends on Google ML Kit, and two of the desktop scripts on Ultralytics YOLO (AGPL-3.0); those keep their own terms.
