# Baseline

An Android app that films tennis from behind the baseline, saves only the points, and reports what to work on.

Everything runs on the phone; nothing is uploaded unless you share a video yourself. This is an early version. It was
worked out on matches filmed on two visits to indoor courts, one of them with two doubles matches. It has not been tried outdoors.

## What it does

- Films with the widest lens the phone has, keeps focus and brightness set for the court, and rests the screen while you play.
- Saves each point as a video inside the app. Name a session, search for it by name or date, and watch all points or a highlights reel.
- Shares or saves any point, or the highlights, when you ask. Nothing goes to the gallery by itself.
- Keeps score by itself, for singles or doubles: it follows the ball, judges where it landed and works out the score. Points it is unsure
  about are listed for a quick check, and you can overrule any of them, during the match or afterwards.
- Names each shot, such as "Topspin forehand", with an estimated speed and spin, and shows where your shots landed.
- Suggests what to work on, the three most useful first, with half speed examples from your own points. In doubles you tap which player
  is you, and the tips and shots are then only yours.

- [`app/`](app): the Android app (Kotlin, Compose)
- [`engine/`](engine): the Python scripts used to work out and check the method
- [`CONTRIBUTING.md`](CONTRIBUTING.md): how to help, and good places to start

## How it saves space

The camera is encoded into a 12 second memory buffer. `PlayDetector` listens for ball hits and watches for swings.
When a point starts, the clip is written from 2.5 seconds before the first hit. It goes on through soft touches, running, and a player
who leaves the picture, and ends a few seconds after the last sign of play. Footage between points is dropped from
memory and never reaches storage. A video that turns out to hold two points is parted afterwards.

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

Add `-Pfast` to build an app that runs at full speed, which matters for the ball tracking. Add `-Pside` to build a second app that installs
next to the real one, for trying things out without touching your recordings.

The tests use ball-hit times and body positions taken from three recordings, with no footage. On the parts labelled by eye, the detector
kept 96% of play, skipped 59% of dead time and cut no point in two.

Debug builds accept `--ez simulateHits true` when launched with `adb shell am start`, which fakes a rally so saving can be tested without a court.

## Known limits

- Leaving the app ends the recording. Points already saved are kept, and so is everything if the phone dies, except the point being played.
- Filming uses a lot of power: about a third of a full charge an hour on a Galaxy S25 with the first version. At 5% the app stops and saves.
- One camera behind the baseline. Only the near player's strokes are measured.
- Automatic scoring is a helper, not a referee. It knows who serves, and which game it is, for most points. Who won a point is harder:
  of 23 points marked by hand it got 14 right with no help. So check the points it asks about; each answer settles others too. Balls landing at the far end are the hardest to call, and a phone on the floor sees too little of the court.
- Scoring needs the phone on its side with the court in view. Upright videos are saved but not scored.
- Speed and spin are estimates from one camera, not radar. They are left out when the measurements disagree.
- The scoreboard is drawn by the app over the video. It is not part of files you share.
- A serve from the far end that nobody returns can be missed. The score allows for that, but cannot know who won the point.
- In doubles, only the player nearest the baseline is measured, not a partner at the net.
- A soft shot at the far end that the microphone does not hear can still end a point early.
- Uninstalling the app deletes its videos unless you choose to keep its data. Save the ones you want first.
- Some time between points is still kept, mostly ball bouncing before a serve.

## Licence

[MIT](LICENSE). The app depends on Google ML Kit, and two of the desktop scripts on Ultralytics YOLO (AGPL-3.0); those keep their own terms.
