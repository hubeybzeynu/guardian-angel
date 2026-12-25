mkdir -p look; rm -f look/*
adb install -g -r android/FileLink.apk
shot() { adb exec-out screencap -p > "look/$1.png"; }
# Taps the centre of the n-th element (from 0) whose text or description starts with $1.
tap() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb pull -q /sdcard/u.xml /tmp/u.xml >/dev/null; python3 - "$1" "${2:-0}" <<'P'
import re,sys,subprocess
t=open('/tmp/u.xml').read(); w=re.escape(sys.argv[1]); n=int(sys.argv[2])
m=re.findall(r'<node[^>]*?(?:text|content-desc)="%s[^"]*"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"'%w,t)
print(sys.argv[1],len(m))
if len(m)>n:
  a,b,c,d=map(int,m[n]);subprocess.run(['adb','shell','input','tap',str((a+c)//2),str((b+d)//2)])
elif sys.argv[1] in ('Skip','Next') and 'Story' not in t:
  # the moving 3D story cannot always be read: its two buttons are always at the same place
  w,h=map(int,re.findall(r'(\d+)x(\d+)',subprocess.run(['adb','shell','wm','size'],capture_output=True,text=True).stdout)[-1])
  if sys.argv[1]=='Skip': subprocess.run(['adb','shell','input','tap',str(int(w*.9)),str(int(h*.065))])
P
}
up() { adb shell input swipe 500 1800 500 500 300; sleep 2; }
# A slow emulator's own launcher can stop answering and put its message over everything: close that first.
quiet() { adb shell settings put global hide_error_dialogs 1; adb shell settings put secure anr_show_background 0; tap "Wait" >/dev/null; sleep 1; }
open_app() { quiet; adb shell monkey -p "$P" -c android.intent.category.LAUNCHER 1 >/dev/null; sleep 3; quiet; }
skip() { for i in 1 2 3; do adb shell input tap $(adb shell wm size | tail -1 | tr -d '\r' | sed 's/.*: //' | awk -Fx '{print int($1*.87), int($2*.075)}'); sleep 1; done; }
settle() { for i in 1 2 3 4 5 6; do adb shell dumpsys window | grep mCurrentFocus | grep -q "$P/" && break; adb shell input keyevent 4; sleep 1; done; open_app; sleep 6; }
if ! tail -1 .github/look.txt | grep -q short; then
# The real app: its sign-in screen must not offer a demo.
sleep 25
P=com.filelink.app; open_app; sleep 9; shot 01-real-intro
tap Next; sleep 1; shot 01a-story-moving; sleep 3; shot 01b-story; tap Next; sleep 4; shot 01c-story; tap Next; sleep 4; shot 01d-story; adb shell input swipe 500 1500 500 700 200; sleep 1; shot 01e-story-moving; sleep 4; shot 01f-story
adb shell input swipe 300 700 800 760 500; sleep 2; shot 01g-turned; adb shell input tap 540 700; adb shell input tap 540 700; sleep 3; shot 01h-near; adb logcat -d | grep -iE 'chromium|webgl' | tail -30 > look/web.txt
skip; sleep 4; shot 02a-after-skip; settle; shot 02-real-login; tap "Try the demo"
adb shell am force-stop $P
fi
# FileLink Demo, next to it: opens by itself.
adb install -g -r android/FileLink-Demo.apk
P=com.filelink.app.demo; open_app; sleep 20; shot 02b-demo-story; skip; sleep 5; settle; sleep 12; shot 03-rooms
tap "Design Studio"; sleep 8; tap "Menu"; sleep 2; tap "Control"; sleep 5; shot 20-no-pc; adb shell settings put secure immersive_mode_confirmations confirmed; shot 20a; tap "Screen"; sleep 5; shot 21-practice; adb shell input swipe 300 950 800 1200 600; sleep 1; shot 22-slid; tap "Full screen"; sleep 3; tap "Got it"; sleep 1; shot 30-full; tap "Mouse settings"; sleep 2; shot 31-box; tap "Pointer size smaller"; tap "Pointer size smaller"; sleep 1; shot 32-smaller
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 4; shot 33-side-box; tap "Close settings"; sleep 1; shot 34-side; adb shell settings put system user_rotation 0; sleep 4; shot 35-back-up
tap "Keyboard"; sleep 4; shot 36-typing; adb shell input text "hello"; sleep 1; shot 37-typed; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 2; shot 38-closed; adb shell input keyevent 4; sleep 2
tap "Menu"; sleep 2; shot 40-menu; tap "Settings"; sleep 1; shot 41-loading; sleep 3; shot 42-settings; tap "PC passwords"; sleep 3; shot 43-passwords; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 2; tap "Menu"; sleep 2; tap "Your rooms"; sleep 4; shot 27-rooms
tap "Computer Lab"; sleep 8; shot 04-wall; tap "Menu"; sleep 2; tap "Devices"; sleep 4; shot 50-devices; tap "LAB-PC-04"; sleep 3; tap "Details"; sleep 6; shot 51-details; adb shell input swipe 500 1800 500 700 400; sleep 2; shot 52-details; adb shell input swipe 500 1800 500 700 400; sleep 2; shot 53-details; adb shell input keyevent 4; sleep 2; adb shell input keyevent 4; sleep 2; tap "Menu"; sleep 2; tap "Control"; sleep 5; shot 04x-control; tap "Power"; sleep 3; shot 04x-power; tap "Shut down"; sleep 1; shot 04x-power-pressed; sleep 2; tap "All at once"; sleep 1; shot 04y-power-choice; tap "Shut down" 1; sleep 2; shot 04z-power-notice; sleep 4; shot 04z2-power-notice; if tail -1 .github/look.txt | grep -q short; then adb logcat -d | grep -E "FATAL" > look/crash.txt; exit 0; fi; adb shell input keyevent 4; sleep 2; tap "Message"; sleep 3; shot 04x-message; adb shell input keyevent 4; sleep 2; tap "Screen"; sleep 3; shot 04x-screen; tap "Select PC"; sleep 3; shot 04x-select; adb shell input keyevent 4; sleep 1; adb shell input keyevent 4; sleep 2; tap "Menu"; sleep 2; tap "PCs"; sleep 4; up; shot 04b-wall
tap "Add a PC"; sleep 4; shot 04c-add; tap Next; sleep 7; shot 04d-code; tap Close; sleep 3
adb shell input swipe 500 500 500 1800 300; sleep 1
tap "LAB-PC-04, on"; sleep 7; shot 05-pc-files
tap "Room storage"; sleep 4; shot 05b-room-files; tap "Project_Report"; sleep 1; shot 05b2-opening; sleep 4; shot 05b3-opened; adb shell input keyevent 4; sleep 2; settle
tap "LAB-PC-08"; sleep 3; tap "Menu"; sleep 2; shot 05b4-menu; tap "Control"; sleep 5; shot 05c-control
tap "Menu"; sleep 2; tap "Ask AI"; sleep 4; shot 05d-ai; tap "Menu"; sleep 2; tap "Tasks"; sleep 7; shot 05e-tasks
tap "Menu"; sleep 2; shot 06-menu
tap "Devices"; sleep 4; shot 07-devices
adb shell input keyevent 4; sleep 2; tap "Menu"; sleep 2; tap "Plans"; sleep 5; shot 07b-plans
adb shell input keyevent 4; sleep 2; tap "Menu"; sleep 2; tap "Settings"; sleep 3; tap "Profile"; sleep 6; shot 07c-profile; tap "Icon graduation cap"; sleep 5; shot 07d-picked; adb shell input keyevent 4; sleep 2; tap "Connectors"; sleep 6; shot 07e-connectors; tap "New connector"; sleep 3; shot 07f-new; tap "Create"; sleep 5; shot 07g-link; tap "Copy link"; sleep 2; shot 07h-copied; tap "Done"; sleep 2; adb shell input keyevent 4; sleep 2; adb shell input keyevent 4; sleep 2
tap "Menu"; sleep 2; shot 07i-menu; tap "Devices"; sleep 4; tap "LAB-PC-04"; sleep 9; shot 08-pc-page; up; shot 09-pc-page
tap "Last 7 days"; sleep 4; up; up; up; shot 12-recordings
tap "Play"; sleep 5; shot 13-playing
adb shell input keyevent 4; sleep 2; shot 14-back
cp /tmp/u.xml look/last.xml
adb logcat -d | grep -E "FATAL|AndroidRuntime: |FileLink|chromium" | tail -80 > look/crash.txt || true
adb shell "cmd uimode night no"; sleep 5; shot 15-light; adb shell input keyevent 4; sleep 2; adb shell input keyevent 4; sleep 2; shot 16-light
