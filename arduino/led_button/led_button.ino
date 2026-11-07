// LED + button circuit from RECORDING_PLAN.md, powered from pin 8 so the LED can blink.
// Red lead: pin 8 (or 5V for a steady light, which needs no sketch). Black lead: GND.
// The LED blinks while the button is held down.
const int OUTPUT_PIN = 8;

void setup() {
  pinMode(OUTPUT_PIN, OUTPUT);
}

void loop() {
  digitalWrite(OUTPUT_PIN, HIGH);
  delay(500);
  digitalWrite(OUTPUT_PIN, LOW);
  delay(500);
}
