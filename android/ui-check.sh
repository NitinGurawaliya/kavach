#!/usr/bin/env bash
# Runs the app on an emulator with made-up contacts and calls, and saves screenshots to android/shots.
# Used by .github/workflows/ui-check.yml.
set -x
PKG=app.kavach.guard
mkdir -p shots
shot() { sleep "${2:-2}"; adb exec-out screencap -p > "shots/$1.png"; }
start() { adb shell am start -n $PKG/.MainActivity "$@"; }
# Tap the first thing on screen whose text or description is exactly $1.
tap() {
  for try in 1 2 3; do
    adb shell rm -f /sdcard/w.xml
    adb shell uiautomator dump /sdcard/w.xml >/dev/null
    adb exec-out cat /sdcard/w.xml > w.xml
    python3 - "$1" <<'PY' > tap.txt
import re,sys
s=open('w.xml',encoding='utf8').read()
for n in re.findall(r'<node [^>]*>',s):
    if f'text="{sys.argv[1]}"' in n or f'content-desc="{sys.argv[1]}"' in n:
        a=list(map(int,re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"',n).groups()))
        print((a[0]+a[2])//2,(a[1]+a[3])//2); break
PY
    if [ -s tap.txt ]; then adb shell input tap $(cat tap.txt); return; fi
    sleep 1
  done
  echo "NOT FOUND: $1" | tee -a shots/problems.txt
}

adb install -r app/build/outputs/apk/debug/app-debug.apk
start; shot 01-setup 6
for p in CALL_PHONE READ_PHONE_STATE READ_PHONE_NUMBERS READ_CONTACTS WRITE_CONTACTS READ_CALL_LOG WRITE_CALL_LOG POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p; done
adb shell cmd role add-role-holder android.app.role.DIALER $PKG
start; shot 02-setup-details 3
adb shell am force-stop $PKG

i=0
for row in "Asha Sharma:9800000001:1" "Ravi Kumar:9800000002:1" "Dr. Mehta Clinic:9800000003:0" "Neha:9800000004:1" "Papa Office:9800000005:0" "Zoya Khan:9800000006:0"; do
  IFS=: read -r name num star <<< "$row"; i=$((i+1))
  adb shell content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n: --bind starred:i:$star
  adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$i --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'$name'"
  adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$i --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:$num --bind data2:i:2"
done
now=$(($(date +%s)*1000))
log() { adb shell content insert --uri content://call_log/calls --bind number:s:$1 --bind type:i:$2 --bind duration:i:$3 --bind date:l:$((now-$4*60000)) --bind new:i:0; }
log 7000012345 1 22 5; log 9800000001 2 184 40; log 9800000001 1 65 55; log 8800011111 3 0 130; log 9800000003 1 240 1500; log 7000055555 1 35 1600; log 9800000006 5 0 4000
cut=$((now-5*60000+4000)); warn=$((now-1600*60000+4000))
cat > prefs.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
<boolean name="setupDone" value="true" /><string name="language">en</string><string name="consentAt">2026-01-01T00:00:00Z</string>
<string name="familyId">demo</string><string name="deviceToken">demo</string><string name="kavachLine">+12605297181</string>
<string name="serverUrl">https://kavach.invalid</string><string name="dashboardUrl">https://kavach.invalid/f/demo</string><string name="childWhatsapp">+919800000002</string><string name="childName">Ravi</string>
<string name="protectedCalls">[{"n":"7000012345","t":$cut,"l":"scam","c":true},{"n":"7000055555","t":$warn,"l":"caution","c":false}]</string>
</map>
XML
adb push prefs.xml /data/local/tmp/kavach.xml
adb shell chmod 644 /data/local/tmp/kavach.xml
adb shell run-as $PKG mkdir -p shared_prefs
adb shell run-as $PKG cp /data/local/tmp/kavach.xml shared_prefs/kavach.xml

adb logcat -c
start; shot 03-recents 5
adb shell input tap 400 1100; shot 04-recents-open
start; tap Contacts; shot 05-contacts
tap "Asha Sharma"; shot 06-detail
adb shell input keyevent BACK; tap Keypad; sleep 1; tap 2; tap 7; tap 4; shot 07-keypad-names
adb shell am start -a android.intent.action.DIAL -d tel:9812345678 $PKG; shot 08-keypad-number
adb shell am force-stop $PKG; start; sleep 2; tap "More options"; shot 09-menu 1; tap Settings; shot 10-settings

adb shell input keyevent BACK; sleep 1; adb shell input keyevent HOME; sleep 1
adb emu gsm call 7000098765; shot 11-incoming-heads-up 1; shot 11-incoming-heads-up-later 2
# The phone must ring: Android has to hold the incoming-call notification (id 41).
adb shell dumpsys notification --noredact | grep "NotificationRecord(" | grep "pkg=$PKG" | cut -c1-160 > shots/notification.txt
adb logcat -b events -d | grep -E "notification_|am_kill|am_proc_start" | grep "$PKG" | cut -c1-240 >> shots/notification.txt
grep -q "id=41 " shots/notification.txt || echo "NO RINGING NOTIFICATION" | tee -a shots/problems.txt
adb shell am start -n $PKG/.MainActivity; sleep 1; tap "Return to call"; shot 12-incoming
tap Answer; shot 13-talking 3
tap Hold; shot 14-hold; tap Hold; sleep 1
tap Keypad; sleep 1; tap 5; shot 15-in-call-keypad; tap "Hide keypad"
tap Mute; shot 16-muted 1
tap End; shot 18-ended 0.6
sleep 3; start; shot 19-recents-after

for s in listening caution scam two waiting cut; do adb shell am force-stop $PKG; adb shell am start -n $PKG/.ui.GalleryActivity -e state $s; shot 20-gallery-$s 3; done
adb shell cmd uimode night yes; adb shell am force-stop $PKG; start; shot 30-dark-recents 4; tap Keypad; shot 31-dark-keypad
adb shell am force-stop $PKG; adb shell "run-as $PKG sed -i 's/>en</>hi</' shared_prefs/kavach.xml"; adb shell cmd uimode night no; start; shot 32-hindi-recents 5
adb shell am force-stop $PKG; adb shell am start -n $PKG/.ui.GalleryActivity -e state scam; shot 33-hindi-scam 3
adb logcat -d -s Kavach:I AndroidRuntime:E > shots/log.txt
grep -A25 "FATAL EXCEPTION" shots/log.txt && exit 1
exit 0
