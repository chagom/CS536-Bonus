// Pocket Runner: an obstacle-running game for the two-button OLED circuit.
// A small robot runs along the ground. Jump over crates and duck under drones.
//
// Wiring: jump button to pin 2 and GND, duck button to pin 12 and GND, and a 128x64 SSD1306
// I2C OLED on SDA, SCL, 5V, and GND. No libraries to install; only Wire is used.
// Serial at 115200 logs each event with its time, to compare with recorded video.

#include <Wire.h>

// Joining Wi-Fi stalls the game for seconds where the network is missing; on laptop USB, Serial is enough.
#define USE_WIFI 0
#if USE_WIFI && __has_include("secrets.h")
#include "secrets.h"
#include <WiFiS3.h>
#include <WiFiUdp.h>
#define SELF_CHECK_OVER_WIFI 1
#endif

const int JUMP_PIN = 2;
const int DUCK_PIN = 12;
const int WIDTH = 128, HEIGHT = 64;
const int GROUND_Y = 58;
const int ROBOT_X = 14;
const unsigned long FRAME_MS = 33;
const unsigned long RESTART_DELAY_MS = 1000;

uint8_t screen[WIDTH * HEIGHT / 8];
uint8_t oledAddress = 0;

// 3x5 digits, one row per byte, low three bits.
const uint8_t DIGITS[10][5] = {
  {7, 5, 5, 5, 7}, {2, 6, 2, 2, 7}, {7, 1, 7, 4, 7}, {7, 1, 7, 1, 7}, {5, 5, 7, 1, 1},
  {7, 4, 7, 1, 7}, {7, 4, 7, 5, 7}, {7, 1, 1, 2, 2}, {7, 5, 7, 5, 7}, {7, 5, 7, 1, 7}};

enum ObstacleKind { CRATE, DRONE };

float robotHeight = 0, robotVelocity = 0;
float obstacleX = WIDTH;
ObstacleKind obstacleKind = CRATE;
float speed = 2.2;
unsigned long score = 0, gameOverAt = 0, lastFrame = 0;
bool playing = false, gameOver = false;
bool jumpWasDown = false, duckWasDown = false;

void oledCommand(uint8_t command) {
  Wire.beginTransmission(oledAddress);
  Wire.write((uint8_t)0x00);
  Wire.write(command);
  Wire.endTransmission();
}

bool oledAnswers(uint8_t address) {
  Wire.beginTransmission(address);
  return Wire.endTransmission() == 0;
}

void oledBegin() {
  const uint8_t setup[] = {0xAE, 0xD5, 0x80, 0xA8, 0x3F, 0xD3, 0x00, 0x40, 0x8D, 0x14, 0x20, 0x00,
                           0xA1, 0xC8, 0xDA, 0x12, 0x81, 0xCF, 0xD9, 0xF1, 0xDB, 0x40, 0xA4, 0xA6,
                           0xAF};
  for (uint8_t command : setup) oledCommand(command);
}

void oledShow() {
  oledCommand(0x21); oledCommand(0); oledCommand(WIDTH - 1);
  oledCommand(0x22); oledCommand(0); oledCommand(HEIGHT / 8 - 1);
  for (size_t sent = 0; sent < sizeof(screen); sent += 16) {
    Wire.beginTransmission(oledAddress);
    Wire.write((uint8_t)0x40);
    Wire.write(screen + sent, 16);
    Wire.endTransmission();
  }
}

void pixel(int x, int y) {
  if (x < 0 || x >= WIDTH || y < 0 || y >= HEIGHT) return;
  screen[x + (y / 8) * WIDTH] |= 1 << (y % 8);
}

void box(int x, int y, int w, int h) {
  for (int i = 0; i < w; i++) for (int j = 0; j < h; j++) pixel(x + i, y + j);
}

void drawScore() {
  char text[8];
  snprintf(text, sizeof(text), "%lu", score);
  int x = WIDTH - 4 * (int)strlen(text) - 2;
  for (char *c = text; *c; c++, x += 4) {
    for (int row = 0; row < 5; row++) {
      for (int column = 0; column < 3; column++) {
        if (DIGITS[*c - '0'][row] & (4 >> column)) pixel(x + column, 2 + row);
      }
    }
  }
}

// Height of the robot's top depends on ducking, which is what lets it pass under a drone.
int robotTall(bool ducking) { return ducking ? 7 : 14; }

void drawRobot(bool ducking) {
  int feet = GROUND_Y - (int)robotHeight;
  int tall = robotTall(ducking);
  box(ROBOT_X, feet - tall, 10, tall - 2);                   // body
  screen[(ROBOT_X + 7) + ((feet - tall + 2) / 8) * WIDTH] &= ~(1 << ((feet - tall + 2) % 8));  // eye
  box(ROBOT_X + 1, feet - 2, 3, 2);                          // wheels
  box(ROBOT_X + 6, feet - 2, 3, 2);
  if (!ducking) pixel(ROBOT_X + 2, feet - tall - 1);         // antenna
}

// A crate stands on the ground. A drone flies low enough to hit a standing robot only.
void obstacleBox(int &x, int &y, int &w, int &h) {
  x = (int)obstacleX;
  if (obstacleKind == CRATE) { w = 8; h = 11; y = GROUND_Y - h; }
  else { w = 13; h = 5; y = GROUND_Y - 15; }
}

void drawObstacle() {
  int x, y, w, h;
  obstacleBox(x, y, w, h);
  box(x, y, w, h);
  if (obstacleKind == DRONE) {
    box(x - 2, y - 2, 6, 1);       // rotors
    box(x + w - 4, y - 2, 6, 1);
  }
}

bool hitsObstacle(bool ducking) {
  int x, y, w, h;
  obstacleBox(x, y, w, h);
  int feet = GROUND_Y - (int)robotHeight;
  int top = feet - robotTall(ducking);
  return ROBOT_X + 10 > x && ROBOT_X < x + w && feet > y && top < y + h;
}

void logEvent(const char *event) {
  Serial.print(millis());
  Serial.print(' ');
  Serial.print(event);
  Serial.print(" score=");
  Serial.println(score);
}

void startGame() {
  robotHeight = robotVelocity = 0;
  obstacleX = WIDTH;
  obstacleKind = CRATE;
  speed = 2.2;
  score = 0;
  playing = true;
  gameOver = false;
  oledCommand(0xA6);   // normal colors
  logEvent("START");
}

// Looks for the OLED again every second, so a fixed wire works without a replug.
// Prints every I2C address that answers, which tells a dead bus from a wrong address.
unsigned long lastScan = 0;
void retryOled() {
  if (millis() - lastScan < 1000) return;
  lastScan = millis();
  Serial.print("I2C scan:");
  int found = 0;
  for (uint8_t address = 1; address < 127; address++) {
    if (oledAnswers(address)) {
      Serial.print(" 0x");
      Serial.print(address, HEX);
      found++;
    }
  }
  Serial.println(found ? "" : " nothing (check VDD, GND, SDA, SCK)");
  if (oledAnswers(0x3C)) oledAddress = 0x3C;
  else if (oledAnswers(0x3D)) oledAddress = 0x3D;
  if (oledAddress != 0) {
    digitalWrite(LED_BUILTIN, LOW);
    oledBegin();
    logEvent("READY");
  }
}

// The self-check lines also go to the laptop over Wi-Fi as UDP datagrams, so the assistant
// hears them when the Arduino runs on a power bank. Joining the network blocks for a few
// seconds, so it is tried at start and then only every 30 s while not playing.
#ifdef SELF_CHECK_OVER_WIFI
WiFiUDP udp;
unsigned long lastJoin = 0;
bool joinedOnce = false;
void joinWifi() {
  if (WiFi.status() == WL_CONNECTED) return;
  if (joinedOnce && (playing || millis() - lastJoin < 30000)) return;
  joinedOnce = true;
  lastJoin = millis();
  WiFi.begin(WIFI_SSID, WIFI_PASS);
  for (int i = 0; i < 20 && WiFi.status() != WL_CONNECTED; i++) delay(250);
  if (WiFi.status() == WL_CONNECTED) {
    udp.begin(LAPTOP_PORT);
    Serial.print("WIFI joined, address ");
    Serial.println(WiFi.localIP());
  } else {
    Serial.println("WIFI not joined");
  }
}
#endif

void report(const String &line) {
  Serial.println(line);
#ifdef SELF_CHECK_OVER_WIFI
  if (WiFi.status() != WL_CONNECTED) return;
  IPAddress target;
  if (strlen(LAPTOP_HOST) == 0 || !target.fromString(LAPTOP_HOST)) target = IPAddress(255, 255, 255, 255);
  udp.beginPacket(target, LAPTOP_PORT);
  udp.print(line);
  udp.endPacket();
#endif
}

// Wiring self-check for the assistant on the laptop. Once a second: whether the OLED answers
// on I2C and the state of both button pins. Every press, on whichever pin it arrives: a
// "press jump" that shows up on pin 12 means the two signal wires are swapped.
unsigned long lastStatus = 0, lastPinCheck = 0;
bool pin2WasDown = false, pin12WasDown = false;
void selfCheck() {
  if (millis() - lastPinCheck >= 20) {   // 20 ms also skips contact bounce
    lastPinCheck = millis();
    bool pin2Down = digitalRead(JUMP_PIN) == LOW, pin12Down = digitalRead(DUCK_PIN) == LOW;
    if (pin2Down && !pin2WasDown) report("PRESS pin2");
    if (pin12Down && !pin12WasDown) report("PRESS pin12");
    pin2WasDown = pin2Down;
    pin12WasDown = pin12Down;
  }
  if (millis() - lastStatus < 1000) return;
  lastStatus = millis();
  // A display that stops answering (a wire pulled while powered) is lost, and searched again.
  if (oledAddress != 0 && !oledAnswers(oledAddress)) {
    oledAddress = 0;
    logEvent("OLED_LOST");
  }
#ifdef SELF_CHECK_OVER_WIFI
  joinWifi();
#endif
  String line = "STATUS oled=";
  line += oledAddress == 0 ? String("none") : String("0x") + String(oledAddress, HEX);
  line += " pin2=";
  line += pin2WasDown ? "down" : "up";
  line += " pin12=";
  line += pin12WasDown ? "down" : "up";
  report(line);
}

// An upload resets the Arduino but not the display. If that cut a transfer short, the display
// can keep holding SDA low and never answer again until the power is cycled. Clocking SCL a
// few times lets it finish the byte and release the bus. (SDA/SCL are A4/A5 on the UNO R4.)
void freeI2cBus() {
  pinMode(A4, INPUT_PULLUP);
  pinMode(A5, OUTPUT);
  for (int i = 0; i < 9 && digitalRead(A4) == LOW; i++) {
    digitalWrite(A5, LOW);
    delayMicroseconds(5);
    digitalWrite(A5, HIGH);
    delayMicroseconds(5);
  }
  pinMode(A5, INPUT_PULLUP);
}

void setup() {
  freeI2cBus();
  pinMode(JUMP_PIN, INPUT_PULLUP);
  pinMode(DUCK_PIN, INPUT_PULLUP);
  pinMode(LED_BUILTIN, OUTPUT);
  Serial.begin(115200);
  Wire.begin();
  Wire.setClock(400000);
  if (oledAnswers(0x3C)) oledAddress = 0x3C;
  else if (oledAnswers(0x3D)) oledAddress = 0x3D;
  if (oledAddress == 0) {
    Serial.println("OLED NOT FOUND: check VCC, GND, SDA, SCL");
    return;
  }
  oledBegin();
  logEvent("READY");
}

void loop() {
  selfCheck();
  if (oledAddress == 0) {   // a wiring problem shows as a fast blink on the board's LED
    digitalWrite(LED_BUILTIN, millis() / 100 % 2);
    retryOled();
    return;
  }
  if (millis() - lastFrame < FRAME_MS) return;
  lastFrame = millis();

  bool jumpDown = digitalRead(JUMP_PIN) == LOW;
  bool duckDown = digitalRead(DUCK_PIN) == LOW;
  bool jumpPressed = jumpDown && !jumpWasDown;
  if (jumpPressed) logEvent("JUMP_BUTTON");
  if (duckDown && !duckWasDown) logEvent("DUCK_BUTTON");
  jumpWasDown = jumpDown;
  duckWasDown = duckDown;

  if (!playing) {
    if (jumpPressed && (!gameOver || millis() - gameOverAt > RESTART_DELAY_MS)) startGame();
  } else {
    bool ducking = duckDown && robotHeight == 0;
    if (jumpPressed && robotHeight == 0) robotVelocity = 4.6;
    robotHeight += robotVelocity;
    robotVelocity -= 0.42;
    if (robotHeight <= 0) { robotHeight = 0; robotVelocity = 0; }

    obstacleX -= speed;
    if (obstacleX < -16) {
      obstacleX = WIDTH + random(0, 50);
      obstacleKind = random(0, 2) == 0 ? CRATE : DRONE;
      score++;
      speed = min(5.0f, speed + 0.08f);
    }
    if (hitsObstacle(ducking)) {
      playing = false;
      gameOver = true;
      gameOverAt = millis();
      oledCommand(0xA7);   // inverted colors: game over is easy to see on camera
      logEvent("GAME_OVER");
    }
  }

  memset(screen, 0, sizeof(screen));
  box(0, GROUND_Y, WIDTH, 1);
  drawObstacle();
  drawRobot(playing && duckDown && robotHeight == 0);
  drawScore();
  oledShow();
}
