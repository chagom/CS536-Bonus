#!/bin/bash
# Runs Recording 5A from scratch with spoken prompts: glasses setup, game upload,
# raw stream recording and the step-by-step wiring guide.
#
#   tools/runner_session.sh                # next free recordings/x3pro-runner-NN.*
#   tools/runner_session.sh x3pro-runner-02
#   NO_UPLOAD=1 tools/runner_session.sh    # the game is already on the Arduino
#   PLAN=led-button tools/runner_session.sh # the LED and button circuit (sketch led_button)
#   MOTION=1 ...                           # end with motion, distance and occlusion steps
#   PREFIX=x3pro-demo-led ...              # recording name prefix
set -u
cd "$(dirname "$0")/.."

PLAN="${PLAN:-runner}"
case "$PLAN" in
    runner) SKETCH=arduino/runner_game; DEFAULT_PREFIX=x3pro-runner ;;
    led-button) SKETCH=arduino/led_button; DEFAULT_PREFIX=x3pro-led ;;
    *) echo "PLAN은 runner 또는 led-button이에요."; exit 1 ;;
esac
PREFIX="${PREFIX:-$DEFAULT_PREFIX}"
NAME="${1:-}"
if [ -z "$NAME" ]; then   # first unused <prefix>-NN
    for n in $(seq -w 1 99); do
        [ -e "recordings/$PREFIX-$n.h264stream" ] || { NAME="$PREFIX-$n"; break; }
    done
fi
GLASSES=A06B4A94816B563
CAMERA="zoom=2.68&down=0.61&right=0.05"
CLI="/Applications/Arduino IDE.app/Contents/Resources/app/lib/backend/resources/arduino-cli"
FQBN=arduino:renesas_uno:unor4wifi
STREAM="recordings/$NAME.h264stream"

say_now() { echo "> $1"; say -v Yuna "$1"; }
press_enter() { read -r -p "  끝나면 Enter > " _; }

if [ -e "$STREAM" ]; then
    echo "$STREAM 이 이미 있어요. 이름 없이 실행하면 빈 번호를 자동으로 골라요."
    exit 1
fi
mkdir -p recordings

# 1. Glasses
say_now "안경을 유에스비로 연결하고 켜 주세요."
until adb devices | grep -q "^$GLASSES[[:space:]]*device"; do sleep 1; done
say_now "안경이 연결됐어요."
pkill -f replay_h264_server.py 2>/dev/null
adb -s "$GLASSES" forward tcp:8081 tcp:8081 >/dev/null
adb -s "$GLASSES" forward tcp:8082 tcp:8082 >/dev/null
adb -s "$GLASSES" shell am force-stop com.goeum.glass_sender
adb -s "$GLASSES" shell am start -n com.goeum.glass_sender/.MainActivity >/dev/null
for _ in $(seq 1 20); do
    curl -s -o /dev/null --max-time 2 "http://127.0.0.1:8082/camera?$CAMERA" && break
    sleep 1
done
echo "${CAMERA//&/ }" > "recordings/${NAME}_camera.txt"

# 2. Game upload
if [ -z "${NO_UPLOAD:-}" ]; then
    say_now "아두이노만 유에스비로 꽂아 주세요. 선은 아직 연결하지 마세요."
    PORT=""
    until [ -n "$PORT" ]; do
        PORT=$("$CLI" board list 2>/dev/null | awk '/renesas_uno|UNO R4/ {print $1; exit}')
        sleep 1
    done
    say_now "코드를 올리는 중이에요."
    if "$CLI" compile --fqbn "$FQBN" "$SKETCH" >/dev/null &&
       "$CLI" upload -p "$PORT" --fqbn "$FQBN" "$SKETCH"; then
        say_now "코드를 올렸어요. 아두이노 유에스비를 빼고 보드 옆에 두세요."
    else
        say_now "코드를 못 올렸어요. 화면을 확인해 주세요."
        exit 1
    fi
    press_enter
fi

# 3. Recording and guide
say_now "빈 보드가 화면에 잘 보이게 앉아 주세요."
press_enter
curl -s -i --no-buffer http://127.0.0.1:8081/h264 -o "$STREAM" &
CURL=$!
trap 'kill $CURL 2>/dev/null' EXIT
sleep 3
if ! kill -0 $CURL 2>/dev/null || [ ! -s "$STREAM" ]; then
    say_now "녹화가 시작되지 않았어요."
    exit 1
fi
say_now "녹화를 시작했어요."
caffeinate -i python3 tools/record_guide.py "$NAME" --plan "$PLAN" ${MOTION:+--motion}
kill $CURL 2>/dev/null
wait $CURL 2>/dev/null
echo "저장: $STREAM ($(du -h "$STREAM" | cut -f1))"
say_now "녹화를 저장했어요."
