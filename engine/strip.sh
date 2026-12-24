#!/bin/bash
# Contact sheet of one stretch of a proxy video. usage: strip.sh proxy.mp4 start seconds fps columns out.jpg [width]
set -e
FF=$(python -c "import imageio_ffmpeg;print(imageio_ffmpeg.get_ffmpeg_exe())")
rows=$(python -c "import math;print(math.ceil($3*$4/$5))")
"$FF" -v error -y -ss "$2" -t "$3" -i "$1" -vf "fps=$4,crop=540:420:0:420,scale=${7:-270}:-2,tile=$5x$rows" -frames:v 1 "$6"
