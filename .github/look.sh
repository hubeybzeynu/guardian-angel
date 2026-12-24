mkdir -p look; rm -f look/*
adb install -r android/FileLink.apk
shot() { adb exec-out screencap -p > "look/$1.png"; }
# Taps the centre of the element whose text is $1.
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null; python3 - "$1" <<'P'
import re,sys,subprocess
m=re.search(r'text="%s"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%re.escape(sys.argv[1]),open('/tmp/u.xml').read())
print(sys.argv[1],bool(m))
if m:
  a,b,c,d=map(int,m.groups());subprocess.run(['adb','shell','input','tap',str((a+c)//2),str((b+d)//2)])
P
}
P=$(aapt2 dump badging android/FileLink.apk 2>/dev/null | grep -oP "package: name='\K[^']+" || true); P=${P:-com.filelink.app}
adb shell monkey -p "$P" -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 2; shot 0-splash; sleep 5; shot 1-intro
W=$(adb shell wm size | grep -oP '\d+x\d+' | tail -1); X=$((${W%x*}*65/100)); 
for n in 2 3 4 5 6; do tap Next; sleep 3; shot $n-intro; done
tap "Start using FileLink"; sleep 3; adb shell dumpsys window | grep mCurrentFocus
for i in 1 2 3 4 5 6; do adb shell input keyevent 4; sleep 1; adb shell dumpsys window | grep -q "$P/" && break; done
adb shell monkey -p "$P" -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 6; shot 7-login
tap "No account yet? Create one"; sleep 2; shot 8-signup
adb shell input swipe 500 1700 500 500; sleep 1; shot 9-legal; tap "Refund Policy"; sleep 2; shot 10-refunds
adb logcat -d | grep -E "FATAL|AndroidRuntime" | head -40 > look/crash.txt || true
