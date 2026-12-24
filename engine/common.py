"""Settings that differ between computers."""
import os,glob,sys
import imageio_ffmpeg
FF=imageio_ffmpeg.get_ffmpeg_exe()
# cpu works everywhere. With an OpenVINO model, "intel:gpu" is several times faster on Intel graphics.
DEVICE=os.environ.get('BASELINE_DEVICE','cpu')
def source(folder,video):
    """The recording for a video id: the one file in folder whose name ends with the id."""
    f=[p for p in glob.glob(os.path.join(folder,f'*{video}.*')) if p.lower().endswith(('.mp4','.mov','.mkv'))]
    if len(f)!=1: sys.exit(f'expected one recording ending in {video} in {folder}, found {len(f)}')
    return f[0].replace('\\','/')
def font(bold=False):
    """A font file, escaped for an ffmpeg filter. Set BASELINE_FONT and BASELINE_FONT_BOLD to choose your own."""
    own=os.environ.get('BASELINE_FONT_BOLD' if bold else 'BASELINE_FONT'); b='bd' if bold else ''; B=' Bold' if bold else ''; D='-Bold' if bold else ''
    for p in [own,f'C:/Windows/Fonts/arial{b}.ttf',f'/System/Library/Fonts/Supplemental/Arial{B}.ttf',f'/usr/share/fonts/truetype/dejavu/DejaVuSans{D}.ttf']:
        if p and os.path.exists(p): return p.replace('\\','/').replace(':','\\:')
    sys.exit('no font found: set BASELINE_FONT and BASELINE_FONT_BOLD to .ttf files')
