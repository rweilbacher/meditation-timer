#!/usr/bin/env python3
"""Turns assets/bells/*.flac back into bells/*.pcm, the form pack.py starts from. Needed once after cloning. Needs ffmpeg."""
import glob,os,subprocess
os.chdir(os.path.dirname(os.path.abspath(__file__)))
n=0
for f in sorted(glob.glob('assets/bells/*.flac')):
    out='bells/'+os.path.basename(f)[:-5]+'.pcm'
    if os.path.exists(out): continue                 # never overwrite a bell that was changed
    subprocess.run(['ffmpeg','-v','error','-i',f,'-f','s16le',out],check=True);n+=1
print(n,'bells unpacked')
