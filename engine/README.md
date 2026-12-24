# Desktop analysis

The scripts used to work out the method on three recordings from December 2026 before it went into the app.
They expect portrait video from a phone behind the baseline, and several limits are tuned to that view.

## Set up

    python -m venv .venv
    .venv/bin/pip install -r engine/requirements.txt      # Windows: .venv\Scripts\pip

Ultralytics downloads `yolo11n-pose.pt` the first time. On Intel graphics, export it with
`yolo export model=yolo11n-pose.pt format=openvino half=True imgsz=448,576`, pass that folder as the model and set `BASELINE_DEVICE=intel:gpu`.

## Run

`REC` is the folder of recordings and `110452` is an id that a file name ends with. Work files go in `work`.

    python engine/prepare.py REC work 110452
    python engine/hits.py work/110452.wav work/hits_110452.npy
    python engine/track.py work/proxy_110452.mp4 work/t_110452_0.npz yolo11n-pose.pt 0 99999 3
    python engine/dense.py 110452 work yolo11n-pose.pt work/proxy_110452.mp4 0 1
    python engine/strokes.py work 110452
    python engine/me.py work 110452
    python engine/check.py work work/proxy_110452.mp4 110452 work/sheet.jpg

Look at every stroke on the contact sheet before trusting the numbers.

- `reviewed.py` holds the corrections made by eye for the example sessions, and `stats.py` compares practice with games using them.
- `fixture.py` exports hit times and body positions for the app's tests.
- `syncut.py` cuts a recording down to play. The original sound is copied byte for byte and each picture keeps its original timing.
- `verify_sync.py` checks a finished cut against the recordings.
- `reel.py` builds a captioned reel from a script such as `examples/reel.json`.

## Licence of the pose model

The scripts are MIT, but Ultralytics YOLO, which `track.py` and `dense.py` use, is AGPL-3.0. Check its terms before building it into something you distribute.
The app does not use it: it uses Google ML Kit.
