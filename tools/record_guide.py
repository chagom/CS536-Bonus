#!/usr/bin/env python3
"""Talks the wearer through a recording in RECORDING_PLAN.md, so nobody has to count seconds.

For each step it says what to do and waits for Enter. It then waits for the hold time, takes
the still, and logs the time. Start the raw stream recording first, in another terminal.

    python3 tools/record_guide.py x3pro-controlled-01
    python3 tools/record_guide.py x3pro-controlled-01 --from 6   # continue from step 6
    python3 tools/record_guide.py x3pro-runner-01 --plan runner  # the two-button game circuit
"""
import argparse
import subprocess
import time
import urllib.request

# (still name, what to do, what to say, seconds to hold)
LED_BUTTON_STEPS = [
    ("empty", "빈 보드", "빈 보드를 보고 계세요.", 10),
    ("resistor", "저항 I10-G15", "저항을 아이 10, 지 15에 꽂으세요.", 8),
    ("led", "LED 긴 다리 A26, 짧은 다리 A27", "엘이디 긴 다리를 에이 26, 짧은 다리를 에이 27에 꽂으세요.", 8),
    ("button", "버튼 E8/F8, E10/F10", "버튼을 이 8, 에프 8, 이 10, 에프 10에 꽂으세요.", 8),
    ("yellow", "노란 선 C26-F15", "노란 선을 씨 26, 에프 15에 꽂으세요.", 8),
    ("red-lead", "빨간 전원선 밖에서 RJ1:2", "빨간 전원선을 보드 밖에서, 2번 칸 바로 옆 안쪽 레일 구멍에 꽂으세요.", 8),
    ("black-lead", "검은 전원선 밖에서 RJ2:2", "검은 전원선을 보드 밖에서, 2번 칸 바로 옆 바깥쪽 레일 구멍에 꽂으세요.", 8),
    ("red-jumper", "빨간 점퍼 RJ1:5-J8", "빨간 점퍼를 5번 칸 바로 옆 안쪽 레일 구멍과 제이 8에 꽂으세요.", 8),
    ("black-jumper", "검은 점퍼 RJ2:28-E27", "검은 점퍼를 28번 칸 바로 옆 바깥쪽 레일 구멍과 이 27에 꽂으세요.", 8),
    ("complete", "완성, 그대로 두기", "완성입니다. 그대로 보고 계세요.", 12),
    ("removed", "노란 선 빼기", "노란 선을 빼세요.", 25),
    ("wrong", "노란 선 C26-F20으로 잘못 꽂기", "노란 선을 씨 26, 에프 20에 꽂으세요.", 12),
    ("fixed", "노란 선 C26-F15로 고치기", "노란 선을 다시 씨 26, 에프 15에 꽂으세요.", 12),
]
RUNNER_STEPS = [
    ("empty", "빈 보드, Arduino는 보드 위쪽(A줄 쪽), USB 뺀 상태", "빈 보드를 보고 계세요. 유에스비는 빼 두세요.", 10),
    ("oled", "OLED 핀 E14 SDA, E15 SCK, E16 VDD, E17 GND, 화면은 아래쪽", "오엘이디 핀을 이 14부터 17까지 꽂으세요. 에스디에이가 14번, 지엔디가 17번입니다.", 8),
    ("jump-button", "왼쪽 큰 점프 버튼 D4/G4, D6/G6", "왼쪽에 점프 버튼을 디 4, 지 4, 디 6, 지 6에 꽂으세요.", 8),
    ("duck-button", "오른쪽 큰 숙이기 버튼 D24/G24, D26/G26", "오른쪽에 숙이기 버튼을 디 24, 지 24, 디 26, 지 26에 꽂으세요.", 8),
    ("red-lead", "빨간 전원선 Arduino 5V - 위쪽 바깥 + 레일 2 (RA2:2)", "빨간 전원선을 아두이노 5볼트와, 2번 칸 바로 옆 위쪽 바깥 플러스 레일 구멍에 꽂으세요.", 8),
    ("black-lead", "검은 전원선 Arduino GND - 위쪽 안쪽 - 레일 2 (RA1:2)", "검은 전원선을 아두이노 지엔디와, 2번 칸 바로 옆 위쪽 안쪽 마이너스 레일 구멍에 꽂으세요.", 8),
    ("oled-gnd", "검은 점퍼 RA1:17 - A17 (OLED GND), 곧게", "검은 점퍼를 에이 17과, 17번 칸 바로 옆 마이너스 레일 구멍에 곧게 꽂으세요.", 8),
    ("oled-vdd", "빨간 점퍼 RA2:16 - A16 (OLED VDD), 곧게", "빨간 점퍼를 에이 16과, 16번 칸 바로 옆 플러스 레일 구멍에 곧게 꽂으세요.", 8),
    ("jump-gnd", "검은 점퍼 RA1:4 - A4, 곧게", "검은 점퍼를 에이 4와, 4번 칸 바로 옆 마이너스 레일 구멍에 곧게 꽂으세요.", 8),
    ("duck-gnd", "검은 점퍼 RA1:24 - A24", "검은 점퍼를 에이 24와, 24번 칸 바로 옆 마이너스 레일 구멍에 곧게 꽂으세요.", 8),
    ("scl", "파란 선 A15 - Arduino SCL", "파란 선을 에이 15와 아두이노 에스씨엘에 꽂으세요.", 8),
    ("sda", "노란 선 A14 - Arduino SDA", "노란 선을 에이 14와 아두이노 에스디에이에 꽂으세요.", 8),
    ("jump-signal", "흰 선 A6 - Arduino 2번", "흰 선을 에이 6과 아두이노 2번에 꽂으세요.", 8),
    ("duck-signal", "초록 선 A26 - Arduino 12번", "초록 선을 에이 26과 아두이노 12번에 꽂으세요.", 8),
    ("complete", "완성, USB 꽂고 화면 켜짐 확인", "유에스비를 꽂고 화면이 켜지는지 보세요.", 12),
    ("swap-off", "USB 빼고 A14, A15 선을 Arduino 쪽에서 바꿔 꽂기", "유에스비를 빼고 파란 선과 노란 선을 아두이노 쪽에서 바꿔 꽂으세요.", 10),
    ("swap-on", "USB 꽂기, 화면이 안 켜져야 정상", "유에스비를 꽂으세요. 화면이 안 켜지면 정상입니다.", 12),
    ("fixed", "USB 빼고 고친 뒤 USB 꽂기", "유에스비를 빼고 선을 고친 다음 다시 꽂으세요.", 12),
]
# Optional ending for Recording 3: the finished board under motion, distance and occlusion.
MOTION_STEPS = [
    ("motion", "고개를 천천히 좌우로", "완성된 보드를 보면서 고개를 천천히 좌우로 움직이세요.", 15),
    ("near", "가까이서 보기", "보드에 조금 가까이 다가가서 보세요.", 10),
    ("far", "멀리서 보기", "보드에서 조금 멀어져서 보세요.", 10),
    ("occluded", "손으로 보드 절반 가리기", "손으로 보드 절반을 가리세요.", 10),
    ("uncovered", "손 치우고 그대로 보기", "손을 치우고 그대로 보세요.", 10),
]
PLANS = {"led-button": LED_BUTTON_STEPS, "runner": RUNNER_STEPS}
HANDS_AWAY_SECONDS = 1


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("name")
    parser.add_argument("--from", dest="first", type=int, default=1)
    parser.add_argument("--plan", choices=PLANS, default="led-button")
    parser.add_argument("--motion", action="store_true", help="end with the motion and occlusion steps")
    parser.add_argument("--dry-run", action="store_true", help="no voice, stills or waiting")
    args = parser.parse_args()
    steps = PLANS[args.plan] + (MOTION_STEPS if args.motion else [])

    def say(text):
        print("  >", text, flush=True)
        if not args.dry_run:
            subprocess.run(["say", "-v", "Yuna", text], check=False)

    def wait(seconds):
        if not args.dry_run:
            time.sleep(seconds)

    with open(f"recordings/{args.name}_events.txt", "a", encoding="utf-8") as log:
        for number, (still, label, spoken, hold) in enumerate(steps, 1):
            if number < args.first:
                continue
            print(f"\n[{number}/{len(steps)}] {label}", flush=True)
            say(spoken)
            input("  끝나면 Enter > ")
            placed = time.strftime("%H:%M:%S")
            wait(HANDS_AWAY_SECONDS)
            say("손 치우세요.")
            wait(hold)
            path = f"recordings/{args.name}_still{number:02d}-{still}.jpg"
            saved = "dry run"
            if not args.dry_run:
                try:
                    with urllib.request.urlopen("http://127.0.0.1:8082/snapshot", timeout=15) as reply:
                        data = reply.read()
                    with open(path, "wb") as file:
                        file.write(data)
                    saved = path
                except OSError as error:
                    saved = f"still failed: {error}"
                    say("사진을 못 찍었어요.")
            print(f"  {saved}", flush=True)
            log.write(f"{number}\t{placed}\t{label}\thold {hold}s\t{saved}\n")
            log.flush()
    say("끝났습니다.")


if __name__ == "__main__":
    main()
