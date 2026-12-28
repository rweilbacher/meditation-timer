import numpy as np, subprocess, sys
from scipy.signal import fftconvolve, butter, sosfilt
SR=48000; rng=np.random.default_rng(4)
def room(x,t=1.8,wet=.16,lp=4500):
    n=int(SR*t*1.3); k=np.arange(n)/SR
    ir=rng.normal(size=n)*np.exp(-6.9*k/t); ir=sosfilt(butter(2,[180,lp],'band',fs=SR,output='sos'),ir)
    ir[:int(.012*SR)]=0; ir/=np.sqrt((ir**2).sum())
    return x+wet*fftconvolve(x,ir)[:len(x)]
def modes(L,ms,att=.004):
    t=np.arange(int(L*SR))/SR; y=np.zeros_like(t)
    for f,a,d,beat in ms:
        beat=min(beat,.9)*.7   # freq, level, decay(s to -60dB), split of the mode pair in Hz
        e=np.exp(-6.9*t/d); a1=1-np.exp(-t/att)
        y+=a*e*a1*(.8*np.sin(2*np.pi*(f-beat/2)*t)+.2*np.sin(2*np.pi*(f+beat/2)*t+.6))
    return y
def strike(y,amp,lo,hi,d=.02):
    n=int(.15*SR); t=np.arange(n)/SR
    amp*=.35; s=sosfilt(butter(2,[lo,hi],'band',fs=SR,output='sos'),rng.normal(size=n))*np.exp(-t/d)*(1-np.exp(-t/.0015))
    y[:n]+=amp*s; return y
B={}
f=222; B['bowl']=(16,[(f,1,19,.7),(f*2.72,.62,12,1.1),(f*5.05,.24,6.5,1.7),(f*7.9,.09,3.2,2.3),(f*11.2,.035,1.6,3)],.007,(.05,300,1800),.16)
f=392; B['temple']=(15,[(f,.9,16,.5),(f*2.76,.5,9.5,.9),(f*5.40,.2,5,1.3),(f*8.93,.06,2.2,2)],.004,(.05,700,4000),.18)
f=98; B['gong']=(18,[(f,.8,19,.4),(f*1.51,.5,16,.7),(f*2.0,.75,15,.5),(f*2.67,.55,12,.9),(f*3.46,.45,10,.8),(f*4.3,.34,8,1.2),(f*5.43,.25,6.5,1.4),(f*6.9,.15,4.5,1.9),(f*8.6,.08,3,2.2)],.022,(.06,120,900),.24)
f=523.25; B['chime']=(12,[(f,.8,10,.3),(f*1.5,.42,9,.3),(f*2.756,.24,5,.6),(f*4.13,.08,3,.9),(f*5.404,.05,1.8,1)],.005,(.03,900,5000),.24)
for n,(L,ms,att,st,wet) in B.items():
    y=room(strike(modes(L,ms,att),*st),wet=wet)
    m=int(2.5*SR); y[-m:]*=np.cos(np.linspace(0,np.pi/2,m))**2
    y*=.82/abs(y).max()
    r=lambda a,b:20*np.log10(np.sqrt((y[int(a*SR):int(b*SR)]**2).mean()))
    print(n,[round(r(a,a+1),1) for a in (0,2,5,9,11)])
    (y*32767).astype('<i2').tofile(n+'.raw')
    subprocess.run(['ffmpeg','-v','error','-y','-f','s16le','-ar','48000','-ac','1','-i',n+'.raw','-ar','24000','-c:a','libmp3lame','-b:a','96k','-reservoir','0','-write_xing','0','-id3v2_version','0','-map_metadata','-1','site/bells/'+n+'-2.mp3'],check=True)
    d=open('site/bells/'+n+'-2.mp3','rb').read(); assert len(d)%288==0 and all(d[i]==255 for i in range(0,len(d),288)); print(len(d))
