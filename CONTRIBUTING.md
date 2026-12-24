# Contributing

Bug reports, court test results and code are all welcome. For anything large, open an issue first so we can agree on the approach.

## Set up

**App:** open the `app` folder in Android Studio, or install JDK 17 and the Android SDK (API 36) and run:

    cd app
    ./gradlew testDebugUnitTest assembleDebug

**Desktop scripts:** Python 3.11. See [engine/README.md](engine/README.md).

## Make a change

1. Fork the repository and create a branch.
2. Keep each pull request to one change.
3. Run the unit tests. They replay ball hits and body positions from three real sessions through the same detector the phone runs,
   and fail if it keeps less than 90% of play or skips less than half of the dead time.
4. If you change detection, put the before and after numbers the tests print in the pull request.
5. Open the pull request. The same tests run on it automatically.

## Where things are

| Folder | What it does |
|---|---|
| `app/.../core` | Hit detection, play detection, stroke measurement and coaching advice. Plain Kotlin, tested without a phone |
| `app/.../record` | Camera, microphone, encoders and saving clips |
| `app/.../ui` | Screens |
| `engine` | Desktop scripts used to work out and check the method |

## Good places to start

- Share or export a clip. The app can't do this yet.
- Take sound times from the microphone's own timestamps (`AudioPipe` in `Encoders.kt`). They are estimated now, and only corrected once they are 0.2 s out.
- Record better sound: it is mono at 64 kbps.
- Skip ball bouncing before a serve, the most common dead time still saved.
- Tell fast forehands from serves in `StrokeAnalyzer.kt`.
- Try it on phones and courts it has not seen, and report what it missed.

## Privacy

Courts are full of other people. Don't add video, audio or photos to the repository. Test data should be hit times and body positions only,
made with `engine/fixture.py`, and only from people who agreed to it.
