#!/bin/bash
# Prueba en emulador (GitHub Actions) con un servidor Plex falso: navega, reproduce y guarda logcat.
set -x
PKG=cl.surco.telefono
mkdir -p prueba
python3 tools/plex_falso.py > prueba/servidor.txt 2>&1 &
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb logcat -c
shot() { sleep "$2"; adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png "prueba/$1.png" >/dev/null; }
tap() { # toca el primer elemento cuyo texto contiene $1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
  xy=$(python3 - "$1" <<'PY'
import re,sys
x=open('/tmp/ui.xml',encoding='utf-8').read()
want=sys.argv[1]
for m in re.finditer(r'text="([^"]*)" resource-id="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',x):
    if (want.startswith("id/") and m.group(2).endswith(want)) or (not want.startswith("id/") and want in m.group(1)):
        a,b,c,d=map(int,m.groups()[2:]); print((a+c)//2,(b+d)//2); break
PY
)
  echo "tap '$1' -> $xy"; [ -n "$xy" ] && adb shell input tap $xy
}
crash() { adb logcat -d | grep -A40 "FATAL EXCEPTION" | head -80; }

adb shell am start -W -n $PKG/.MainActivity
shot 1-vincular 10
crash

adb shell am force-stop $PKG
cat > /tmp/plex.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="clientId">prueba</string>
    <string name="userToken">x</string>
    <string name="serverId">y</string>
    <string name="serverName">Prueba</string>
    <string name="serverToken">x</string>
    <string name="serverUri">http://10.0.2.2:32400</string>
    <string name="sectionId">1</string>
</map>
XML
adb shell "run-as $PKG mkdir -p shared_prefs"
adb shell "run-as $PKG sh -c 'cat > shared_prefs/plex.xml'" < /tmp/plex.xml
adb shell am start -W -n $PKG/.MainActivity
shot 2-inicio 15
crash
tap "BADモード"
shot 3-album 5
tap "Reproducir"
shot 4-sonando 10
crash
echo "=== NOTIFICACION ==="
adb shell dumpsys notification --noredact | grep -B3 -A25 "pkg=cl.surco" | head -60
echo "=== MEDIA SESSION ==="
adb shell dumpsys media_session | grep -A12 "cl.surco" | head -40
echo "=== SERVICIOS ==="
adb shell dumpsys activity services cl.surco.telefono | grep -E "ServiceRecord|isForeground|foregroundId|startRequested" | head -20
adb logcat -d | grep -i -E "MediaNotification|startForeground|ForegroundService|MediaSessionService.*surco|DefaultMediaNotif" | grep -v "onSessionPlaybackStateChanged" | head -30
adb shell input keyevent KEYCODE_MEDIA_PAUSE  # uiautomator no logra «idle» mientras la onda se anima
adb shell input keyevent KEYCODE_BACK
adb shell am start -W -n $PKG/.MainActivity --ei tab 1
shot 5-biblioteca 5
tap "Artistas"
sleep 3
tap "山下達郎"
shot 5b-artista 5
crash
adb shell input keyevent KEYCODE_MEDIA_PAUSE  # uiautomator no logra «idle» mientras la onda se anima
adb shell input keyevent KEYCODE_BACK
adb shell am start -W -n $PKG/.MainActivity --ei tab 2
sleep 2
tap "id/query"
adb shell input text "a"
shot 6-buscar 4
tap "FOR YOU 1"
sleep 3
tap "FOR YOU 1"
shot 7-reproduciendo 8
crash
sleep 50
shot 8-tras-fundido 1
crash
echo "=== DESLIZAR ==="
adb shell dumpsys media_session | grep -m2 "description=" 
adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
y=$(python3 -c "import re;x=open('/tmp/ui.xml',encoding='utf-8').read();m=re.search(r'miniCard\"[^>]*bounds=\"\[\d+,(\d+)\]\[\d+,(\d+)\]',x);print((int(m.group(1))+int(m.group(2)))//2 if m else 285)")
echo "mini y=$y"
adb shell input swipe 250 $y 40 $y 150
sleep 4
adb shell dumpsys media_session | grep -m2 "description="
shot 8b-tras-deslizar 1
crash
adb shell am start -W -n $PKG/.MainActivity --ei tab 3
shot 9-descargas 4

# Ecualizador (Rock) y normalizador por álbum.
adb shell am force-stop $PKG
cat > /tmp/surco.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="font">mixed</string>
    <boolean name="eqOn" value="true" />
    <string name="eqPreset">rock</string>
    <string name="eqGains">4.0,3.0,1.5,-0.5,-1.5,-1.0,1.0,3.0,4.0,4.5</string>
    <float name="eqPreamp" value="-4.5" />
    <string name="norm">album</string>
</map>
XML
adb shell "run-as $PKG sh -c 'cat > shared_prefs/surco.xml'" < /tmp/surco.xml
adb shell am start -W -n $PKG/.MainActivity
sleep 8
tap "BADモード"
sleep 4
tap "Reproducir"
sleep 8
crash
echo "=== EFECTOS DE AUDIO ==="
adb shell dumpsys media.audio_flinger | grep -i -E "dynamics|Effect|session" | head -40
adb logcat -d | grep -i -E "AudioFx|DynamicsProc" | head -20
adb shell input keyevent KEYCODE_MEDIA_PAUSE
adb shell input keyevent KEYCODE_BACK
sleep 2
tap "id/settings"
sleep 3
adb shell input swipe 160 560 160 120 400
adb shell input swipe 160 560 160 120 400
shot ajustes-normalizar 3
for i in 1 2 3 4; do
  adb shell input swipe 160 560 160 160 400; sleep 1
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null; adb pull /sdcard/ui.xml /tmp/ui.xml >/dev/null
  grep -q "Abrir ecualizador" /tmp/ui.xml && break
done
shot ajustes-ecualizador 1
tap "Abrir ecualizador"
shot eq-rock 4
crash
tap "Graves"
shot eq-graves 3
tap "id/eqOn"
shot eq-apagado 3
adb shell input swipe 160 560 160 120 400
shot eq-abajo 2
crash

# Caché: sin servidor, al abrir debe verse lo de la última vez.
adb shell am force-stop $PKG
pkill -f plex_falso.py || true
sleep 1
adb shell am start -W -n $PKG/.MainActivity
shot cache-inicio-sin-servidor 3
adb shell am start -W -n $PKG/.MainActivity --ei tab 1
shot cache-biblioteca-sin-servidor 3
crash

adb logcat -d > prueba/logcat.txt
echo "=== ERRORES ==="
grep -n -A40 "FATAL EXCEPTION" prueba/logcat.txt | head -150 || true
grep -n "cl.surco\|ExoPlayerImplInternal\|MediaSession" prueba/logcat.txt | grep -i -E " E |error|exception" | head -40 || true
echo "=== SERVIDOR ==="
head -60 prueba/servidor.txt
exit 0
