"""Logo provisional de Surco (anillos concéntricos, en blanco) para la app de TV «Surco».
Uso: python3 logo_surco.py            -> solo genera la vista previa en /tmp/surco-tv-preview.png
     python3 logo_surco.py --aplicar  -> además escribe ícono adaptativo, PNG, ic_logo y banner en res/
Placeholder hasta que Antonio entregue el logo definitivo (SVG)."""
import os, sys
from PIL import Image, ImageDraw, ImageFont
REPO=os.path.abspath(os.path.join(os.path.dirname(__file__),"..",".."))
RES=REPO+"/app/src/main/res"; FD=REPO+"/tools/preview/fonts/"
WHITE=(255,255,255); AMBER=(229,160,13); GREY=(169,176,184); BG=(14,15,17)
# Geometría del logo de Surco en un lienzo de 512: anillos r=151 y r=81 (trazo 28) y punto r=28.
RINGS=[(151,28),(81,28)]; DOT=28
# Satélite: círculo afuera del anillo, a las 11, del mismo tamaño que el punto central (r=28, centro a 211).
SAT=(150.5,73.3,28)

def draw_logo(img,cx,cy,scale,color=WHITE):
    S=4; W,H=img.size; m=Image.new("L",(W*S,H*S),0); d=ImageDraw.Draw(m)
    for r,sw in RINGS:
        ro=(r+sw/2)*scale*S; ri=(r-sw/2)*scale*S
        d.ellipse((cx*S-ro,cy*S-ro,cx*S+ro,cy*S+ro),fill=255); d.ellipse((cx*S-ri,cy*S-ri,cx*S+ri,cy*S+ri),fill=0)
    rd=DOT*scale*S; d.ellipse((cx*S-rd,cy*S-rd,cx*S+rd,cy*S+rd),fill=255)
    sx=cx+(SAT[0]-256)*scale; sy=cy+(SAT[1]-256)*scale; rs=SAT[2]*scale*S
    d.ellipse((sx*S-rs,sy*S-rs,sx*S+rs,sy*S+rs),fill=255)
    m=m.resize((W,H),Image.LANCZOS); img.paste(color,(0,0),m)

def vec_logo(cx,cy,scale):
    """pathData de Android: anillos como dos círculos (evenodd) + punto."""
    def circ(r): return f"M{cx-r:.2f},{cy:.2f}a{r:.2f},{r:.2f} 0 1,0 {2*r:.2f},0a{r:.2f},{r:.2f} 0 1,0 {-2*r:.2f},0Z"
    p="".join(circ((r+sw/2)*scale)+circ((r-sw/2)*scale) for r,sw in RINGS)
    def circ_at(x,y,r): return f"M{x-r:.2f},{y:.2f}a{r:.2f},{r:.2f} 0 1,0 {2*r:.2f},0a{r:.2f},{r:.2f} 0 1,0 {-2*r:.2f},0Z"
    sat=circ_at(cx+(SAT[0]-256)*scale, cy+(SAT[1]-256)*scale, SAT[2]*scale)
    return p, circ(DOT*scale)+sat

def launcher_png(px):
    S=px*4; im=Image.new("RGB",(S,S),BG); draw_logo(im,S/2,S/2,S*0.62/512)
    mask=Image.new("L",(S,S),0); ImageDraw.Draw(mask).rounded_rectangle((0,0,S-1,S-1),radius=S*0.22,fill=255)
    out=Image.new("RGBA",(S,S),(0,0,0,0)); out.paste(im,(0,0),mask); return out.resize((px,px),Image.LANCZOS)

def banner(w,h):
    S=4; W,H=w*S,h*S; im=Image.new("RGB",(W,H),BG); d=ImageDraw.Draw(im)
    for x in range(W):
        t=x/W; d.line([(x,0),(x,H)],fill=(int(24-10*t),int(27-11*t),int(30-12*t)))
    draw_logo(im,W*0.2,H/2,H*0.5/330)
    d=ImageDraw.Draw(im)
    fr=ImageFont.truetype(FD+"biz_bold.ttf",int(H*0.085))
    x=W*0.39
    # "Surco" del logotipo (Shin Maru Go Pro Heavy en trazos, sin la fuente)
    import subprocess, io
    svgp=os.path.join(os.path.dirname(__file__),"surco-texto.svg"); vb=[float(v) for v in open(svgp).read().split('viewBox="')[1].split('"')[0].split()]
    th=int(min(H*0.20,(W*0.56)/(vb[2]/vb[3]))); png=subprocess.run(["rsvg-convert","-h",str(th),os.path.join(os.path.dirname(__file__),"surco-texto.svg")],capture_output=True,check=True).stdout
    t=Image.open(io.BytesIO(png)).convert("RGBA"); im.paste(t,(int(x),int(H*0.52-th*0.97)),t)
    y=H*0.52+H*0.06; d.text((x+2,y),"para ",font=fr,fill=GREY,anchor="lt"); d.text((x+2+d.textlength("para ",font=fr),y),"PLEX",font=fr,fill=AMBER,anchor="lt")
    return im.resize((w,h),Image.LANCZOS)

def preview():
    W,H=1280,720; im=Image.new("RGB",(W,H),(14,15,17)); d=ImageDraw.Draw(im)
    f=ImageFont.truetype(FD+"biz_regular.ttf",22); fb=ImageFont.truetype(FD+"biz_bold.ttf",30)
    d.text((60,50),"Surco para PLEX (logo provisional en blanco)",font=fb,fill=(240,240,240))
    # fila de inicio de Android TV
    d.text((60,120),"Inicio de Android TV (banner 320×180)",font=f,fill=(170,170,170))
    x=60
    for i in range(3):
        if i==1: b=banner(320,180); im.paste(b,(x,160)); d.rounded_rectangle((x-4,156,x+324,344),radius=10,outline=(255,255,255),width=4)
        else: d.rounded_rectangle((x,160,x+320,340),radius=8,fill=(40,40,44))
        x+=360
    # ícono de app
    d.text((60,400),"Ícono de la app",font=f,fill=(170,170,170))
    ic=launcher_png(192); im.paste(ic,(60,440),ic)
    ic2=launcher_png(96); im.paste(ic2,(280,488),ic2)
    ic3=launcher_png(48); im.paste(ic3,(400,512),ic3)
    d.text((156,645),"Surco",font=f,fill=(230,230,230),anchor="mt")
    d.text((60,685),"Barra de reproducción: «Surco · artista · álbum»",font=f,fill=(170,170,170))
    # pantalla de vinculación
    d.text((560,400),"Pantalla de vinculación (ic_logo)",font=f,fill=(170,170,170))
    d.rounded_rectangle((560,440,1220,660),radius=12,fill=(18,18,18),outline=(50,50,54),width=2)
    draw_logo(im,640,550,96/512)
    d.text((710,515),"Surco",font=fb,fill=(240,240,240))
    d.text((710,560),"para ",font=f,fill=(169,176,184)); d.text((710+d.textlength("para ",font=f),560),"PLEX",font=f,fill=(229,160,13))
    im.save("/tmp/surco-tv-preview.png")

def aplicar():
    p,dot=vec_logo(54,54,44/330)  # el logo mide ~44 dp: dentro de la zona segura de 66 dp
    open(RES+"/drawable/ic_launcher_foreground.xml","w").write(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <!-- Logo provisional de Surco -->
    <path android:fillType="evenOdd" android:fillColor="#FFFFFFFF" android:pathData="{p}" />
    <path android:fillColor="#FFFFFFFF" android:pathData="{dot}" />
</vector>
''')
    open(RES+"/drawable/ic_launcher_background.xml","w").write('''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <path android:fillColor="#FF0E0F11" android:pathData="M0,0h108v108h-108z" />
</vector>
''')
    lp,ldot=vec_logo(24,24,44/330)
    open(RES+"/drawable/ic_logo.xml","w").write(f'''<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="48dp" android:height="48dp" android:viewportWidth="48" android:viewportHeight="48">
    <!-- Logo provisional de Surco -->
    <path android:fillType="evenOdd" android:fillColor="#FFFFFFFF" android:pathData="{lp}" />
    <path android:fillColor="#FFFFFFFF" android:pathData="{ldot}" />
</vector>
''')
    for dens,px in {"mdpi":48,"hdpi":72,"xhdpi":96,"xxhdpi":144,"xxxhdpi":192}.items():
        im=launcher_png(px); im.save(RES+f"/mipmap-{dens}/ic_launcher.png"); im.save(RES+f"/mipmap-{dens}/ic_launcher_round.png")
    for dens,(w,h) in {"xhdpi":(320,180),"xxhdpi":(480,270),"xxxhdpi":(640,360)}.items():
        banner(w,h).save(RES+f"/drawable-{dens}/banner.png")

preview()
if "--aplicar" in sys.argv: aplicar()
