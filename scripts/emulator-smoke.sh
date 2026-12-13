#!/usr/bin/env bash
set -euo pipefail

apk=${1:-app/build/outputs/apk/debug/app-debug.apk}
package=dev.auredial.app
number=2025550123
contact_number=2025550188
output=$(mktemp -d)
fixture=scripts/fixtures/tts

adb() {
    command adb -e "$@"
}

trap 'adb emu gsm cancel "$number" >/dev/null 2>&1 || true; adb emu gsm cancel "$contact_number" >/dev/null 2>&1 || true; adb shell settings delete secure tts_default_synth >/dev/null 2>&1 || true; rm -rf "$output"' EXIT

retry() {
    local timeout_seconds=$1 deadline=$((SECONDS + $1))
    shift
    until "$@"; do
        if (( SECONDS >= deadline )); then
            printf 'Timed out after %ss waiting for %s\n' "$timeout_seconds" "$*" >&2
            adb shell cmd notification list >&2 || true
            adb shell dumpsys activity activities | sed -n '/ResumedActivity/p' >&2 || true
            if [[ -s "$output/ui.xml" ]]; then
                python3 - "$output/ui.xml" <<'PYTHON'
import sys
import xml.etree.ElementTree as ET
for node in ET.parse(sys.argv[1]).iter("node"):
    label = node.get("text") or node.get("content-desc")
    if label:
        print(node.get("package"), repr(label), "clickable=" + node.get("clickable", ""))
PYTHON
            fi
            adb logcat -d -b crash >&2 || true
            adb logcat -d -s 'TextToSpeech:I' 'AureDialTestVoice:I' >&2 || true
            return 1
        fi
        sleep 2
    done
}

booted() {
    [[ $(adb shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
}

dump_ui() {
    adb shell uiautomator dump /data/local/tmp/auredial-smoke.xml >/dev/null 2>&1 &&
        adb exec-out cat /data/local/tmp/auredial-smoke.xml > "$output/ui.xml"
}

ui_node() {
    local label=$1 click=${2:-false} owner=${3:-$package} coords
    dump_ui || return 1
    coords=$(python3 - "$output/ui.xml" "$label" "$owner" <<'PYTHON'
import re
import sys
import xml.etree.ElementTree as ET

try:
    root = ET.parse(sys.argv[1])
except ET.ParseError:
    sys.exit(1)

matching = [
    node for node in root.iter("node")
    if node.get("package") == sys.argv[3]
    and any(
        sys.argv[2] == value or sys.argv[2] in re.split(r", |\n", value or "")
        for value in (node.get("text"), node.get("content-desc"))
    )
]
for node in sorted(matching, key=lambda node: node.get("clickable") != "true"):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", node.get("bounds")))
    if x1 < x2 and y1 < y2:
        print((x1 + x2) // 2, (y1 + y2) // 2)
        sys.exit(0)
sys.exit(1)
PYTHON
    ) || return 1
    if [[ $click == true ]]; then
        local x y
        read -r x y <<< "$coords"
        adb shell input tap "$x" "$y"
    fi
}

ui_scroll_to() {
    local width height remaining=5
    read -r width height < <(adb shell wm size | awk -F '[: x]+' 'END {print $(NF-1), $NF+0}')
    while ! ui_node "$@"; do
        if (( remaining == 0 )); then return 1; fi
        adb shell input swipe "$((width / 2))" "$((height * 78 / 100))" "$((width / 2))" "$((height * 39 / 100))" 300
        remaining=$((remaining - 1))
    done
}

call_activity_resumed() {
    adb shell dumpsys activity activities > "$output/activity.txt" &&
        grep -Eq 'ResumedActivity[:=].*dev\.auredial\.app/\.CallActivity' "$output/activity.txt"
}

answer_call() {
    if ui_node "Call in progress"; then
        return 0
    fi
    ui_node "Answer" true || true
    return 1
}

call_ended() {
    local notifications
    notifications=$(adb shell cmd notification list) || return 1
    if grep -Fq '|dev.auredial.app|72|' <<< "$notifications"; then
        return 1
    fi
    ! call_activity_resumed
}

missed_notification_count() {
    local keys
    keys=$(adb shell cmd notification list) || return 1
    [[ $(awk -F'|' '$2 == "dev.auredial.app" && $3 == 73 {n++} END {print n+0}' <<< "$keys") == "$1" ]]
}

missed_history_visible() {
    dump_ui || return 1
    python3 - "$output/ui.xml" "$package" <<'PYTHON'
import sys
import xml.etree.ElementTree as ET

nodes = [node for node in ET.parse(sys.argv[1]).iter("node") if node.get("package") == sys.argv[2]]
selected = any(node.get("selected") == "true" and
               any(child.get("text") == "Missed" for child in node.iter("node"))
               for node in nodes)
labels = [node.get("text", "") for node in nodes]
missed = sum(label.startswith("Missed call · ") for label in labels)
other = any(label.startswith(("Incoming call · ", "Declined call · ")) for label in labels)
sys.exit(0 if selected and missed == 2 and not other else 1)
PYTHON
}

notification_present() {
    adb shell dumpsys notification > "$output/notifications.txt" &&
        grep -Eq 'NotificationRecord\(.*pkg=dev\.auredial\.app .*id=72 .*channel=incoming_v2' "$output/notifications.txt"
}

voice_called() {
    adb logcat -d -s 'AureDialTestVoice:I' > "$output/voice.txt" &&
        grep -Fq 'Incoming number reached offline voice' "$output/voice.txt"
}

capture() {
    if [[ -n ${AURE_TEST_SCREENSHOTS:-} ]]; then
        mkdir -p "$AURE_TEST_SCREENSHOTS"
        adb exec-out screencap -p > "$AURE_TEST_SCREENSHOTS/$1.png"
    fi
}

in_landscape() {
    adb exec-out screencap -p > "$output/orientation.png" || return 1
    python3 - "$output/orientation.png" <<'PYTHON'
import struct
import sys
with open(sys.argv[1], "rb") as image:
    header = image.read(24)
if len(header) != 24 or header[12:16] != b"IHDR":
    sys.exit(1)
width, height = struct.unpack(">II", header[16:24])
sys.exit(0 if width > height else 1)
PYTHON
}

preview_called() {
    adb logcat -d -s 'AureDialTestVoice:I' > "$output/voice.txt" &&
        grep -Fq 'Preview reached offline voice' "$output/voice.txt"
}

install_voice_fixture() {
    local android_jar="$ANDROID_HOME/platforms/android-36/android.jar"
    local tools="$ANDROID_HOME/build-tools/35.0.0"
    mkdir -p "$output/classes" "$output/dex"
    javac --release 8 -classpath "$android_jar" -d "$output/classes" "$fixture/"*.java
    "$tools/d8" --min-api 29 --lib "$android_jar" --output "$output/dex" \
        "$output/classes/dev/auredial/testvoice/"*.class
    "$tools/aapt2" link -I "$android_jar" --manifest "$fixture/AndroidManifest.xml" \
        --min-sdk-version 29 --target-sdk-version 35 -o "$output/unsigned.apk"
    zip -q -j "$output/unsigned.apk" "$output/dex/classes.dex"
    keytool -genkeypair -storetype PKCS12 -keystore "$output/test-voice.p12" -storepass android \
        -alias test-voice -keyalg RSA -keysize 2048 -validity 2 -dname "CN=AureDial CI" >/dev/null 2>&1
    "$tools/apksigner" sign --ks "$output/test-voice.p12" --ks-pass pass:android \
        --out "$output/test-voice.apk" "$output/unsigned.apk"
    adb install -r "$output/test-voice.apk"
    adb shell settings put secure tts_default_synth dev.auredial.testvoice
}

timeout 240 adb wait-for-device
retry 240 booted
adb install -r "$apk"
install_voice_fixture
adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

adb shell am start -W -a android.intent.action.DIAL -d "tel:+1$number" -n "$package/.MainActivity"
keypad_passed=true
if retry 30 ui_node "+1$number"; then
    capture keypad
    retry 25 ui_node "5" true
    retry 25 ui_node "+1${number}5"
    retry 25 ui_node "Delete digit" true
    retry 25 ui_node "+1$number"
    adb shell am start -W -a android.intent.action.DIAL -d "tel:+12025550199" -n "$package/.MainActivity"
    retry 25 ui_node "+12025550199"
    for action in INSERT INSERT_OR_EDIT; do
        if [[ $action == INSERT ]]; then
            option="Create contact"
            args=(-t vnd.android.cursor.dir/raw_contact)
        else
            option="Add to existing contact"
            args=(-t vnd.android.cursor.item/contact)
        fi
        retry 25 ui_node "Save contact" true
        retry 25 ui_node "Create contact"
        retry 25 ui_node "Add to existing contact"
        capture save-number
        editor=$(adb shell cmd package resolve-activity --brief -a "android.intent.action.$action" "${args[@]}" | tail -1 | tr -d '\r')
        fixture_editor=dev.auredial.testvoice/.ContactIntentActivity
        if [[ $editor != */* ]]; then
            adb shell pm enable "$fixture_editor"
            editor=$fixture_editor
        fi
        echo "Checking $action with $editor"
        retry 25 ui_node "$option" true
        if [[ $editor == "$fixture_editor" ]]; then
            retry 20 ui_node "$action +12025550199" false dev.auredial.testvoice
            adb shell input keyevent KEYCODE_BACK
            adb shell pm disable "$fixture_editor"
        else
            contact_editor_started() {
                adb shell dumpsys activity activities | grep -F "ResumedActivity" | grep -F "${editor%%/*}/" >/dev/null
            }
            retry 20 contact_editor_started
            adb shell input keyevent KEYCODE_BACK
        fi
        adb shell am start -W -a android.intent.action.DIAL -d "tel:+12025550199" -n "$package/.MainActivity"
        retry 25 ui_node "+12025550199"
    done
    echo "PASS: keypad dispatches new-contact and existing-contact actions"
    retry 25 ui_node "8" true
    adb shell settings put system accelerometer_rotation 0
    adb shell settings put system user_rotation 1
    retry 20 in_landscape
    retry 25 ui_node "+120255501998"
    adb shell input keyevent KEYCODE_BACK
    retry 25 ui_node "Recents"
    adb shell settings put system user_rotation 0
    retry 25 ui_node "Contacts"
    echo "PASS: external numbers open once; edits survive rotation and Back returns to Recents"
else
    keypad_passed=false
fi

# Check the panel before the dialer role can grant contacts or phone access.
permission_choice() {
    ui_node "$1" true com.google.android.permissioncontroller ||
        ui_node "$1" true com.android.permissioncontroller
}

identity_granted() {
    dump_ui &&
        [[ $(awk -F 'text="Access granted"' '{matches += NF - 1} END {print matches + 0}' "$output/ui.xml") -ge 2 ]]
}

adb shell am force-stop "$package"
adb shell am start -W -n "$package/.MainActivity"
retry 30 ui_node "Settings" true
retry 30 ui_node "Incoming call setup" true
retry 30 ui_node "Contacts and SIM" true
retry 30 ui_node "Contact and SIM access"
retry 30 ui_node "Allow contacts" true
retry 30 permission_choice "Allow"
retry 30 ui_node "Access granted"

# After two refusals, Android no longer shows this permission prompt.
for attempt in 1 2; do
    retry 30 ui_node "Allow SIM information" true
    retry 30 permission_choice "Don’t allow"
done
retry 30 ui_node "Change in Android settings"
capture contact-sim-access-denied
retry 30 ui_node "Manage permissions in Android" true
retry 30 ui_node "Звонки" false com.android.settings
retry 30 ui_node "Permissions" false com.android.settings
capture application-info
echo "PASS: Android Settings displays the installed app as Звонки"
adb shell pm clear-permission-flags "$package" android.permission.READ_PHONE_STATE user-set user-fixed
adb shell pm grant "$package" android.permission.READ_PHONE_STATE
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Contact and SIM access"
retry 30 identity_granted
capture contact-sim-access-granted
retry 30 ui_node "Close" true
retry 30 ui_node "Contacts and SIM" true
retry 30 identity_granted
echo "PASS: Contacts and SIM opens with denied or granted permissions and refreshes after Android settings"

adb shell am force-stop "$package"
published=$(adb shell date -u +%Y-%m-%d | tr -d '\r')
downloaded=$(adb shell date +%s | tr -d '\r')
adb shell run-as "$package" mkdir -p no_backup shared_prefs
printf '%s\n%s000\n1\n+1%s\n' "$published" "$downloaded" "$number" |
    adb shell -T "run-as $package sh -c 'cat > no_backup/ftc-spam-v1'"
printf '<map><boolean name="enabled" value="true" /></map>\n' |
    adb shell -T "run-as $package sh -c 'cat > shared_prefs/ftc_spam.xml'"
adb shell am start -W -n "$package/.MainActivity"
adb shell cmd role add-role-holder --user 0 android.app.role.DIALER "$package"
adb shell pm grant "$package" android.permission.POST_NOTIFICATIONS
adb shell pm grant "$package" android.permission.READ_CONTACTS

adb shell input keyevent KEYCODE_HOME
adb shell cmd appops set "$package" USE_FULL_SCREEN_INTENT deny
adb emu gsm call "$number"
retry 30 notification_present
retry 30 voice_called
if call_activity_resumed; then
    echo "Expected voice while the full-screen call activity was closed" >&2
    exit 1
fi
echo "PASS: call notification and offline voice with the call activity closed"
adb shell cmd statusbar expand-notifications
retry 35 ui_node "Answer" true com.android.systemui
retry 30 call_activity_resumed
retry 30 ui_node "Call in progress"
capture connected-from-notification
retry 30 ui_node "Mute" true
retry 30 ui_node "Unmute" true
retry 30 ui_node "Mute"
retry 30 ui_node "End call" true
retry 30 call_ended
missed_notification_count 0
echo "PASS: Answer in the system notification opens the connected call UI, controls the microphone and ends the call"

adb shell cmd appops set "$package" USE_FULL_SCREEN_INTENT allow
adb shell input keyevent KEYCODE_SLEEP
sleep 1
adb emu gsm call "$number"
retry 30 call_activity_resumed
retry 30 ui_node "Decline"
retry 30 ui_node "Spam complaints · FTC"
capture incoming-locked
retry 30 ui_node "Decline" true
retry 30 call_ended
missed_notification_count 0
echo "PASS: a locked screen opens AureDial and Decline rejects the incoming call"

adb shell input keyevent KEYCODE_WAKEUP
adb shell wm dismiss-keyguard
adb shell am start -W -n "$package/.MainActivity"
retry 30 ui_node "Protection" true
retry 30 ui_scroll_to "FTC call complaints" true
ftc_disabled() {
    adb shell run-as "$package" cat shared_prefs/ftc_spam.xml | grep -Fq 'name="enabled" value="false"'
}
retry 15 ftc_disabled
echo "PASS: cached FTC matches warn on an incoming call, and the source can be disabled"

adb shell input keyevent KEYCODE_HOME
for count in 1 2; do
    adb emu gsm call "$number"
    retry 30 notification_present
    adb emu gsm cancel "$number"
    retry 30 call_ended
    retry 30 missed_notification_count 1
done
adb shell cmd statusbar expand-notifications
retry 30 ui_node "Missed calls: 2" true com.android.systemui
retry 30 missed_history_visible
capture missed-history
retry 30 missed_notification_count 0
echo "PASS: two unanswered GSM calls update one AureDial notification; tapping opens the missed-call history"

adb emu gsm call "$number"
retry 30 call_activity_resumed
retry 35 answer_call
capture connected
# Android can reuse the task with CallActivity still on top for an explicit MAIN launch.
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Back to call" true
retry 30 call_activity_resumed
retry 30 ui_node "Call in progress"
echo "PASS: the app reopens an active call"
retry 30 ui_node "Bluetooth" true
retry 30 ui_node "No Bluetooth headset is available for calls."
retry 30 ui_node "Connect a device"
capture bluetooth-devices
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Audio output" true
retry 30 ui_node "Speaker"
capture audio-output
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Dial" true
retry 30 ui_node "Close keypad"
capture call-keypad
retry 30 ui_node "5" true
retry 30 ui_node "Close keypad" true
retry 30 ui_node "End call" true
retry 30 call_ended
echo "PASS: Answer connects the call and End call disconnects it"

adb shell pm grant dev.auredial.testvoice android.permission.WRITE_CONTACTS
adb shell pm grant "$package" android.permission.READ_CONTACTS
adb shell am start -W -n dev.auredial.testvoice/.SeedContactsActivity
adb shell am force-stop "$package"
adb shell am start -W -n "$package/.MainActivity"
retry 30 ui_node "Recents"
retry 30 ui_node "$number"
capture recents
retry 30 ui_node "$number" true
retry 30 ui_node "Call history" true
retry 30 ui_node "Back"
capture call-history
retry 30 ui_node "Back" true
retry 30 ui_node "Recordings for this call" true
retry 30 ui_node "Import audio"

recording_filename=auredial-archive-fixture.wav
python3 - "$output/$recording_filename" <<'PYTHON'
import struct
import sys
import wave
import math
with wave.open(sys.argv[1], "wb") as output:
    output.setparams((1, 2, 16000, 0, "NONE", "not compressed"))
    output.writeframes(b"".join(struct.pack("<h", int(3200 * math.sin(2 * math.pi * 440 * i / 16000)))
                                for i in range(13 * 16000)))
PYTHON
adb shell mkdir -p /sdcard/Download
adb push "$output/$recording_filename" "/sdcard/Download/$recording_filename"
docs=$(adb shell cmd package resolve-activity --brief -a android.intent.action.OPEN_DOCUMENT \
    -c android.intent.category.OPENABLE -t 'audio/*' | tr -d '\r' | tail -n1 | cut -d/ -f1)
retry 30 ui_node "Import audio" true
if ! ui_node "$recording_filename" true "$docs"; then
    retry 25 ui_node "Show roots" true "$docs"
    retry 25 ui_node "Downloads" true "$docs"
    retry 25 ui_node "$recording_filename" true "$docs"
fi
retry 30 ui_node "$recording_filename"
capture linked-recordings
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Missed" true
retry 30 ui_node "All" true

# Exercise navigation and sheets with motion enabled after testing call controls
# at Android's reduced-motion setting.
adb shell settings put global animator_duration_scale 1
retry 30 ui_node "Contacts" true
retry 30 ui_node "Create contact"
retry 30 ui_node "All contacts"
retry 30 ui_node "Atlas Support"
retry 30 ui_node "Mira Chen"
retry 30 ui_node "AS"
retry 30 ui_node "Contact photo"
capture contacts
retry 30 ui_node "Favorites" true
retry 30 ui_node "Mira Chen"
retry 30 ui_node "Contact photo"
if ui_node "Atlas Support"; then
    echo "Non-favorite contact shown in Favorites" >&2
    exit 1
fi
capture favorites
retry 30 ui_node "Mira Chen" true
retry 30 ui_node "Send message"
retry 30 ui_node "Edit contact"
retry 30 ui_node "Contact photo"
capture number-details
retry 30 ui_node "Block" true
retry 30 ui_node "Block this number?"
capture block-confirmation
retry 30 ui_node "Block" true
retry 30 ui_node "Protection" true
retry 30 ui_node "Call protection"
capture protection
retry 30 ui_scroll_to "Blocked numbers"
retry 30 ui_scroll_to "+12025550188"
capture blocked-numbers
retry 30 ui_scroll_to "Remove +12025550188" true
retry 30 ui_scroll_to "No entries"
echo "PASS: contact photo in the directory, favorites and number details; initials for a contact without a photo; block-list changes"

# The layout must keep each touch target in place when T9 inserts or removes contacts.
dial_targets() {
    python3 - "$output/ui.xml" "$package" <<'PYTHON'
import sys
import xml.etree.ElementTree as ET

nodes = list(ET.parse(sys.argv[1]).iter("node"))
for label in ("5", "0", "Call"):
    node = next((n for n in nodes if n.get("package") == sys.argv[2]
                 and label in (n.get("text"), n.get("content-desc"))), None)
    if node is None:
        sys.exit("Dial target missing: " + label)
    print(label, node.get("bounds"))
PYTHON
}
adb shell wm size 900x1600
adb shell settings put system font_scale 1.35
retry 30 ui_node "Dial" true
retry 25 ui_node "6" true
retry 25 ui_node "6"
initial_targets=$(dial_targets)
retry 25 ui_node "4" true
retry 25 ui_node "Mira Chen"
[[ $(dial_targets) == "$initial_targets" ]]
capture keypad-t9-compact
retry 25 ui_node "9" true
retry 25 ui_node "649"
[[ $(dial_targets) == "$initial_targets" ]]
if ui_node "Mira Chen"; then
    echo "T9 kept a contact after the query stopped matching" >&2
    exit 1
fi
retry 25 ui_node "Delete digit" true
retry 25 ui_node "Mira Chen"
for digit in 7 2; do retry 25 ui_node "$digit" true; done
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
retry 20 in_landscape
retry 30 ui_node "Mira Chen"
retry 30 ui_node "0"
capture keypad-t9-landscape
retry 30 ui_node "Mira Chen" true
retry 30 ui_node "+12025550188"
adb shell settings put system user_rotation 0
adb shell wm size reset
adb shell settings put system font_scale 1.0
retry 30 ui_node "+12025550188"
adb shell input keyevent KEYCODE_BACK
echo "PASS: compact T9 keeps digits and Call in place; landscape selection survives rotation"

retry 30 ui_node "Settings" true
retry 30 ui_node "Caller announcement"
capture settings
retry 30 ui_node "Incoming call setup" true
retry 30 ui_node "Contacts and SIM"
capture call-setup
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Call recording" true
retry 30 ui_node "Why is recording unavailable?" true
retry 30 ui_node "Close"
capture recording
retry 30 ui_node "Close" true
retry 30 ui_node "Why is recording unavailable?"
retry 30 ui_node "$recording_filename" true
retry 30 ui_node "Play recording" true
retry 20 ui_node "Pause recording"
capture archived-playback
retry 20 ui_node "Pause recording" true
retry 30 ui_node "Export audio" true
if ui_node "Show roots" true "$docs"; then
    retry 25 ui_node "Downloads" true "$docs"
fi
retry 30 ui_node "SAVE" true "$docs"
retry 30 ui_node "Audio exported"
exported=$(adb shell 'ls -1 /sdcard/Download' | tr -d '\r' | awk '/auredial-archive-fixture/ && $0 != "auredial-archive-fixture.wav" {print; exit}')
test -n "$exported"
adb pull "/sdcard/Download/$exported" "$output/export.wav"
cmp "$output/$recording_filename" "$output/export.wav"
retry 30 ui_node "Delete recording" true
retry 30 ui_node "Delete this recording?"
retry 30 ui_node "Delete recording" true
retry 30 ui_node "No recordings"
echo "PASS: a call-linked audio file can be imported, played, exported byte-for-byte, and deleted"
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Search settings" true
adb shell input text volume
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Caller announcement" true
retry 30 ui_node "Voice ready"
retry 30 ui_node "Play test announcement" true
retry 30 preview_called
capture voice
retry 30 ui_scroll_to "Announcement text" true
retry 30 ui_node "Template" true
adb shell input text 'Please%s{caller}'
retry 30 ui_node "Save" true
retry 30 ui_node "Play test announcement" true
custom_preview_called() {
    adb logcat -d -s 'AureDialTestVoice:I' | grep -F 'Custom preview reached offline voice' >/dev/null
}
retry 30 custom_preview_called
capture voice-template
retry 30 ui_scroll_to "Voice settings" true
retry 30 ui_scroll_to "Speech engine"
capture voice-options
retry 30 ui_node "Speech engine" true
retry 30 ui_node "System default"
capture voice-selection
adb shell input keyevent KEYCODE_BACK
retry 30 ui_scroll_to "Speech rate · 100%"
adb shell input keyevent KEYCODE_BACK
retry 30 ui_node "Settings"
echo "PASS: call setup, settings search, custom voice text and engine picker"

adb shell cmd uimode night yes
retry 30 ui_node "Recents" true
retry 30 ui_node "Search"
capture recents-dark
adb shell cmd locale set-app-locales "$package" --user 0 --locales ru-RU
retry 30 ui_node "Недавние"
capture recents-ru-dark
adb shell settings put system font_scale 1.35
retry 30 ui_node "Контакты" true
retry 30 ui_node "Все контакты"
capture contacts-ru-large
echo "PASS: the Russian app locale, dark theme and larger text"

adb emu gsm call "$contact_number"
retry 30 call_activity_resumed
retry 30 ui_node "Входящий звонок"
retry 30 ui_node "Mira Chen"
retry 30 ui_node "Фото контакта"
capture incoming-ru
retry 30 ui_node "Принять" true
retry 30 ui_node "Разговор"
retry 30 ui_node "Фото контакта"
capture connected-ru
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
retry 20 in_landscape
retry 30 ui_node "Завершить"
capture connected-landscape
adb shell settings put system user_rotation 0
retry 30 ui_node "Завершить" true
retry 30 call_ended
retry 30 ui_node "Недавние" true
retry 30 ui_node "Фото контакта"
echo "PASS: a saved caller's photo appears while ringing, during a call and in recents with large text and motion enabled"

adb shell wm size 900x1600
retry 30 ui_node "Контакты" true
retry 30 ui_node "Все контакты"
capture contacts-compact
adb shell wm size reset

adb shell logcat -d -b crash > "$output/crashes.txt"
if grep -Fq "Process: $package," "$output/crashes.txt"; then
    cat "$output/crashes.txt"
    exit 1
fi
echo "PASS: no AureDial crash recorded"
if [[ -n ${AURE_TEST_DIAGNOSTICS:-} ]]; then
    mkdir -p "$AURE_TEST_DIAGNOSTICS"
    adb shell dumpsys gfxinfo "$package" > "$AURE_TEST_DIAGNOSTICS/gfxinfo.txt"
    adb shell dumpsys meminfo "$package" > "$AURE_TEST_DIAGNOSTICS/meminfo.txt"
fi

[[ $keypad_passed == true ]]
