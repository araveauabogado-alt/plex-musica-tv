#!/bin/bash
# Prueba en emulador (GitHub Actions): abre la app, simula una sesión sin servidor y guarda capturas y logcat.
set -x
PKG=cl.surco.telefono
mkdir -p prueba
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS || true
adb logcat -c
shot() { sleep "$2"; adb shell screencap -p /sdcard/s.png; adb pull /sdcard/s.png "prueba/$1.png"; }

adb shell am start -W -n $PKG/.MainActivity
shot 1-vincular 12

# Sesión ficticia: servidor inalcanzable → modo sin conexión.
adb shell am force-stop $PKG
cat > /tmp/plex.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <string name="clientId">prueba</string>
    <string name="userToken">x</string>
    <string name="serverId">y</string>
    <string name="serverName">Prueba</string>
    <string name="serverToken">x</string>
    <string name="serverUri">http://10.0.2.2:9</string>
    <string name="sectionId">1</string>
</map>
XML
adb shell "run-as $PKG mkdir -p shared_prefs"
adb shell "run-as $PKG sh -c 'cat > shared_prefs/plex.xml'" < /tmp/plex.xml
adb shell run-as $PKG cat shared_prefs/plex.xml
adb shell am start -W -n $PKG/.MainActivity
shot 2-inicio 20
adb shell am start -W -n $PKG/.MainActivity --ei tab 1
shot 3-biblioteca 5
adb shell am start -W -n $PKG/.MainActivity --ei tab 3
shot 4-descargas 5
adb shell am start -W -n $PKG/.MainActivity --ei tab 2
shot 5-buscar 4

adb logcat -d > prueba/logcat.txt
grep -n -A40 "FATAL EXCEPTION" prueba/logcat.txt | head -120 || true
grep -n -B2 -A30 "AndroidRuntime" prueba/logcat.txt | head -80 || true
exit 0
