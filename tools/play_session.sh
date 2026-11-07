#!/bin/bash
# Recording 5B: films the game being played and saves the Arduino's Serial log with
# laptop times, so button presses can be lined up with the video. No stills.
#
#   tools/play_session.sh            # next free recordings/x3pro-runner-play-NN.*
set -u
cd "$(dirname "$0")/.."

GLASSES=A06B4A94816B563
CAMERA="zoom=2.68&down=0.61&right=0.05"
CLI="/Applications/Arduino IDE.app/Contents/Resources/app/lib/backend/resources/arduino-cli"
MINUTES="${MINUTES:-4}"

NAME="${1:-}"
if [ -z "$NAME" ]; then
    for n in $(seq -w 1 99); do
        [ -e "recordings/x3pro-runner-play-$n.h264stream" ] || { NAME="x3pro-runner-play-$n"; break; }
    done
fi
STREAM="recordings/$NAME.h264stream"
SERIAL_LOG="recordings/${NAME}_serial.txt"
[ -e "$STREAM" ] && { echo "$STREAM 이 이미 있어요."; exit 1; }
mkdir -p recordings

say_now() { echo "> $1"; say -v Yuna "$1"; }

say_now "안경과 아두이노를 유에스비로 연결해 주세요."
until adb devices | grep -q "^$GLASSES[[:space:]]*device"; do sleep 1; done
PORT=""
until [ -n "$PORT" ]; do
    PORT=$("$CLI" board list 2>/dev/null | awk '/renesas_uno|UNO R4/ {print $1; exit}')
    sleep 1
done
adb -s "$GLASSES" forward tcp:8081 tcp:8081 >/dev/null
adb -s "$GLASSES" forward tcp:8082 tcp:8082 >/dev/null
if ! curl -s -o /dev/null --max-time 2 "http://127.0.0.1:8082/camera?$CAMERA"; then
    adb -s "$GLASSES" shell am start -n com.goeum.glass_sender/.MainActivity >/dev/null
    for _ in $(seq 1 20); do
        curl -s -o /dev/null --max-time 2 "http://127.0.0.1:8082/camera?$CAMERA" && break
        sleep 1
    done
fi
echo "${CAMERA//&/ }" > "recordings/${NAME}_camera.txt"

# Serial log, one laptop time per line.
python3 - "$PORT" "$SERIAL_LOG" <<'EOF' &
import os, sys, termios, time
port, path = sys.argv[1], sys.argv[2]
fd = os.open(port, os.O_RDONLY | os.O_NOCTTY)
attrs = termios.tcgetattr(fd)
attrs[4] = attrs[5] = termios.B115200
attrs[3] &= ~(termios.ICANON | termios.ECHO)
attrs[0] = attrs[1] = 0
termios.tcsetattr(fd, termios.TCSANOW, attrs)
with open(path, "a", encoding="utf-8") as log:
    pending = b""
    while True:
        pending += os.read(fd, 256)
        while b"\n" in pending:
            line, pending = pending.split(b"\n", 1)
            text = line.decode(errors="replace").strip()
            if text:
                stamp = time.strftime("%H:%M:%S") + ".%03d" % (time.time() % 1 * 1000)
                log.write(f"{stamp} {text}\n")
                log.flush()
                print(f"  {stamp} {text}", flush=True)
EOF
SERIAL=$!

curl -s -i --no-buffer http://127.0.0.1:8081/h264 -o "$STREAM" &
CURL=$!
trap 'kill $CURL $SERIAL 2>/dev/null' EXIT
sleep 3
if ! kill -0 $CURL 2>/dev/null || [ ! -s "$STREAM" ]; then
    say_now "녹화가 시작되지 않았어요."
    exit 1
fi

say_now "녹화를 시작했어요. 화면이 잘 보이게 고개를 고정하고 ${MINUTES}분 동안 플레이하세요. 점프와 숙이기를 다섯 번 이상, 게임 오버도 한 번 해 주세요."
for left in $(seq "$MINUTES" -1 1); do
    sleep 60
    [ "$left" -gt 1 ] && say_now "$((left - 1))분 남았어요."
done
kill $CURL $SERIAL 2>/dev/null
wait $CURL 2>/dev/null
echo "저장: $STREAM ($(du -h "$STREAM" | cut -f1)), 버튼 기록 $(grep -c BUTTON "$SERIAL_LOG" 2>/dev/null || echo 0)개"
say_now "끝났어요. 녹화를 저장했어요."
