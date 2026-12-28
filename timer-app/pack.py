#!/usr/bin/env python3
"""Packs bells/*.pcm (16-bit, 24 kHz, left and right in turn) into assets/bells/*.flac without any loss, and checks that. Needs ffmpeg."""
import glob,json,os,subprocess
from concurrent.futures import ThreadPoolExecutor
os.makedirs('assets/bells',exist_ok=True)
def pack(p):
    name=os.path.basename(p)[:-4];out=f'assets/bells/{name}.flac';pcm=['-f','s16le','-ar','24000','-ac','2']
    z=subprocess.run(['ffmpeg','-v','error',*pcm,'-i',p,'-c:a','flac','-compression_level','12','-lpc_type','cholesky','-lpc_passes','4','-max_prediction_order','12','-frame_size','8192','-strict','-2','-exact_rice_parameters','1','-map_metadata','-1','-y',out+'.tmp.flac'])
    assert z.returncode==0
    d=open(out+'.tmp.flac','rb').read();os.remove(out+'.tmp.flac')
    at,last=4,0                                    # keep the first header block only; the rest is padding
    head=d[at+4:at+38];assert d[at]&127==0
    while not last: last=d[at]>>7;at+=4+int.from_bytes(d[at+1:at+4],'big')
    d=b'fLaC\x80\x00\x00\x22'+head+d[at:];open(out,'wb').write(d)
    back=subprocess.run(['ffmpeg','-v','error','-i',out,'-f','s16le','-'],capture_output=True).stdout
    assert back==open(p,'rb').read(),name
    return out,os.path.getsize(p),len(d)
names={x['file'] for x in json.load(open('bells/bells.json'))};assert names=={os.path.basename(p)[:-4] for p in glob.glob('bells/*.pcm')},'bells.json and the files differ'
with ThreadPoolExecutor() as e: r=list(e.map(pack,sorted(glob.glob('bells/*.pcm'))))
for f in glob.glob('assets/bells/*'):
    if f not in {x[0] for x in r}: os.remove(f)
print(f'{len(r)} bells packed without loss: {sum(x[1] for x in r)} -> {sum(x[2] for x in r)} bytes')
