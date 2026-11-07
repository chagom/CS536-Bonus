package com.goeum.bonusglass.partb.circuit;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;

/** Single source of truth for circuits shown by the phone setup flow. */
public final class CircuitCatalog {
    private static final TerminalRef SOURCE_5V = TerminalRef.of("source", "5v");
    private static final TerminalRef SOURCE_GND = TerminalRef.of("source", "gnd");
    private static final TerminalRef RESISTOR_A = TerminalRef.of("resistor", "a");
    private static final TerminalRef RESISTOR_B = TerminalRef.of("resistor", "b");
    private static final TerminalRef LED_ANODE = TerminalRef.of("led", "anode");
    private static final TerminalRef LED_CATHODE = TerminalRef.of("led", "cathode");

    private static final ReferenceNet POWER = net("power", "Power",
            SOURCE_5V, RESISTOR_A);
    private static final ReferenceNet LED_DRIVE = net("led_drive", "Resistor to LED",
            RESISTOR_B, LED_ANODE);
    private static final ReferenceNet GROUND = net("ground", "Ground",
            LED_CATHODE, SOURCE_GND);

    private static final CircuitDefinition LED_MVP = new CircuitDefinition(
            "led-basic-mvp",
            "Basic LED Circuit",
            "A small circuit connecting power, a resistor, an LED, and ground. Assemble it in any order.",
            "Beginner · Initial MVP",
            "5–10 min",
            Arrays.asList("Small breadboard", "1 LED", "1 resistor",
                    "22 AWG solid-core wire", "Power supply or Arduino"),
            Arrays.asList(
                    new ComponentDefinition("source", "POWER_SOURCE", "Power source",
                            Arrays.asList(
                                    new TerminalDefinition("5v", "5V", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE))),
                    new ComponentDefinition("resistor", "RESISTOR", "Current-limiting resistor",
                            Arrays.asList(
                                    new TerminalDefinition("a", "Terminal A", TerminalDefinition.Polarity.NONE),
                                    new TerminalDefinition("b", "Terminal B", TerminalDefinition.Polarity.NONE))),
                    new ComponentDefinition("led", "LED", "LED",
                            Arrays.asList(
                                    new TerminalDefinition("anode", "Anode", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("cathode", "Cathode", TerminalDefinition.Polarity.NEGATIVE)))),
            Arrays.asList(POWER, LED_DRIVE, GROUND),
            Arrays.asList(required(POWER), required(LED_DRIVE), required(GROUND)));

    // Push button between the supply and the resistor: 5V -> button -> resistor -> LED -> GND.
    private static final TerminalRef BUTTON_A = TerminalRef.of("button", "a");
    private static final TerminalRef BUTTON_B = TerminalRef.of("button", "b");
    private static final ReferenceNet BUTTON_POWER = net("power", "Power to button",
            SOURCE_5V, BUTTON_A);
    private static final ReferenceNet BUTTON_RESISTOR = net("button_resistor", "Button to resistor",
            BUTTON_B, RESISTOR_A);

    private static final CircuitDefinition LED_BUTTON = new CircuitDefinition(
            "led-button",
            "LED with Push Button",
            "Press the button to light the LED: power, a push button, a resistor, an LED, and ground. Assemble it in any order.",
            "Beginner",
            "10–15 min",
            Arrays.asList("Small breadboard", "1 red LED", "1 resistor", "1 push button (4 legs)",
                    "22 AWG solid-core wire", "Red and black supply wires"),
            Arrays.asList(
                    new ComponentDefinition("source", "POWER_SOURCE", "Power source",
                            Arrays.asList(
                                    new TerminalDefinition("5v", "5V", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE))),
                    new ComponentDefinition("button", "PUSH_BUTTON", "Push button",
                            Arrays.asList(
                                    new TerminalDefinition("a", "Side A legs", TerminalDefinition.Polarity.NONE),
                                    new TerminalDefinition("b", "Side B legs", TerminalDefinition.Polarity.NONE))),
                    new ComponentDefinition("resistor", "RESISTOR", "Current-limiting resistor",
                            Arrays.asList(
                                    new TerminalDefinition("a", "Terminal A", TerminalDefinition.Polarity.NONE),
                                    new TerminalDefinition("b", "Terminal B", TerminalDefinition.Polarity.NONE))),
                    new ComponentDefinition("led", "LED", "Red LED",
                            Arrays.asList(
                                    new TerminalDefinition("anode", "Anode (long leg)", TerminalDefinition.Polarity.POSITIVE),
                                    new TerminalDefinition("cathode", "Cathode (short leg)", TerminalDefinition.Polarity.NEGATIVE)))),
            Arrays.asList(BUTTON_POWER, BUTTON_RESISTOR, LED_DRIVE, GROUND),
            Arrays.asList(required(BUTTON_POWER), required(BUTTON_RESISTOR), required(LED_DRIVE),
                    required(GROUND)));

    private static final TerminalRef DINO_5V = TerminalRef.of("dino_arduino", "5v");
    private static final TerminalRef DINO_GND = TerminalRef.of("dino_arduino", "gnd");
    private static final TerminalRef DINO_D2 = TerminalRef.of("dino_arduino", "d2");
    private static final TerminalRef DINO_D12 = TerminalRef.of("dino_arduino", "d12");
    private static final TerminalRef DINO_SDA = TerminalRef.of("dino_arduino", "sda");
    private static final TerminalRef DINO_SCL = TerminalRef.of("dino_arduino", "scl");
    private static final TerminalRef OLED_VCC = TerminalRef.of("dino_oled", "vcc");
    private static final TerminalRef OLED_GND = TerminalRef.of("dino_oled", "gnd");
    private static final TerminalRef OLED_SDA = TerminalRef.of("dino_oled", "sda");
    private static final TerminalRef OLED_SCL = TerminalRef.of("dino_oled", "scl");
    private static final TerminalRef JUMP_BUTTON_GND = TerminalRef.of("jump_button", "gnd");
    private static final TerminalRef JUMP_BUTTON_SIGNAL = TerminalRef.of("jump_button", "signal");
    private static final TerminalRef CROUCH_BUTTON_GND = TerminalRef.of("crouch_button", "gnd");
    private static final TerminalRef CROUCH_BUTTON_SIGNAL = TerminalRef.of("crouch_button", "signal");
    private static final ReferenceNet DINO_POWER = net("dino_power", "5V to OLED",
            DINO_5V, OLED_VCC);
    private static final ReferenceNet DINO_GROUND = net("dino_ground", "Shared ground",
            DINO_GND, OLED_GND, JUMP_BUTTON_GND, CROUCH_BUTTON_GND);
    private static final ReferenceNet DINO_SDA_NET = net("dino_sda", "OLED SDA",
            DINO_SDA, OLED_SDA);
    private static final ReferenceNet DINO_SCL_NET = net("dino_scl", "OLED SCL",
            DINO_SCL, OLED_SCL);
    private static final ReferenceNet DINO_JUMP = net("dino_jump", "Jump button to pin 2",
            DINO_D2, JUMP_BUTTON_SIGNAL);
    private static final ReferenceNet DINO_CROUCH = net("dino_crouch", "Crouch button to pin 12",
            DINO_D12, CROUCH_BUTTON_SIGNAL);

    private static final CircuitDefinition DINO_GAME = new CircuitDefinition(
            "arduino-dino-game",
            "Arduino Dino Game",
            "Build an OLED Dino game with separate jump and crouch buttons. Connections may be assembled in any order.",
            "Intermediate",
            "25–40 min",
            Arrays.asList("Arduino UNO R4 WiFi", "USB Type-C cable", "Breadboard",
                    "I2C OLED display (confirm SSD1306 module)", "2 momentary push buttons",
                    "Several jumper wires", "Arduino IDE with Adafruit SSD1306 and GFX libraries"),
            Arrays.asList(
                    component("dino_arduino", "MICROCONTROLLER", "Arduino UNO R4 WiFi",
                            terminal("5v", "5V", TerminalDefinition.Polarity.POSITIVE),
                            terminal("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE),
                            terminal("d2", "Digital pin 2", TerminalDefinition.Polarity.NONE),
                            terminal("d12", "Digital pin 12", TerminalDefinition.Polarity.NONE),
                            terminal("sda", "SDA", TerminalDefinition.Polarity.NONE),
                            terminal("scl", "SCL", TerminalDefinition.Polarity.NONE)),
                    component("dino_oled", "OLED_DISPLAY", "I2C OLED display",
                            terminal("vcc", "VCC", TerminalDefinition.Polarity.POSITIVE),
                            terminal("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE),
                            terminal("sda", "SDA", TerminalDefinition.Polarity.NONE),
                            terminal("scl", "SCL", TerminalDefinition.Polarity.NONE)),
                    component("jump_button", "PUSH_BUTTON", "Jump button",
                            terminal("gnd", "Ground side", TerminalDefinition.Polarity.NONE),
                            terminal("signal", "Pin 2 side", TerminalDefinition.Polarity.NONE)),
                    component("crouch_button", "PUSH_BUTTON", "Crouch button",
                            terminal("gnd", "Ground side", TerminalDefinition.Polarity.NONE),
                            terminal("signal", "Pin 12 side", TerminalDefinition.Polarity.NONE))),
            Arrays.asList(DINO_POWER, DINO_GROUND, DINO_SDA_NET, DINO_SCL_NET,
                    DINO_JUMP, DINO_CROUCH),
            requiredAll(DINO_POWER, DINO_GROUND, DINO_SDA_NET, DINO_SCL_NET,
                    DINO_JUMP, DINO_CROUCH));

    private static final TerminalRef RADAR_5V = TerminalRef.of("radar_arduino", "5v");
    private static final TerminalRef RADAR_GND = TerminalRef.of("radar_arduino", "gnd");
    private static final TerminalRef RADAR_D2 = TerminalRef.of("radar_arduino", "d2");
    private static final TerminalRef RADAR_D3 = TerminalRef.of("radar_arduino", "d3");
    private static final TerminalRef RADAR_D4 = TerminalRef.of("radar_arduino", "d4");
    private static final TerminalRef RADAR_D10 = TerminalRef.of("radar_arduino", "d10");
    private static final TerminalRef RADAR_D11 = TerminalRef.of("radar_arduino", "d11");
    private static final TerminalRef RADAR_D12 = TerminalRef.of("radar_arduino", "d12");
    private static final TerminalRef RADAR_A4 = TerminalRef.of("radar_arduino", "a4");
    private static final TerminalRef RADAR_A5 = TerminalRef.of("radar_arduino", "a5");
    private static final ReferenceNet RADAR_POWER = net("radar_power", "Shared 5V power",
            RADAR_5V, ref("ultrasonic", "vcc"), ref("radar_servo", "vcc"), ref("radar_lcd", "vcc"));
    private static final ReferenceNet RADAR_GROUND = net("radar_ground", "Shared ground",
            RADAR_GND, ref("ultrasonic", "gnd"), ref("radar_servo", "gnd"),
            ref("radar_lcd", "gnd"), ref("radar_buzzer", "negative"),
            ref("red_resistor", "b"), ref("green_resistor", "b"));
    private static final ReferenceNet RADAR_TRIG = net("radar_trig", "Ultrasonic Trig to pin 11",
            RADAR_D11, ref("ultrasonic", "trig"));
    private static final ReferenceNet RADAR_ECHO = net("radar_echo", "Ultrasonic Echo to pin 10",
            RADAR_D10, ref("ultrasonic", "echo"));
    private static final ReferenceNet RADAR_SERVO = net("radar_servo_signal", "Servo signal to pin 12",
            RADAR_D12, ref("radar_servo", "signal"));
    private static final ReferenceNet RADAR_LCD_SDA = net("radar_lcd_sda", "LCD SDA to A4",
            RADAR_A4, ref("radar_lcd", "sda"));
    private static final ReferenceNet RADAR_LCD_SCL = net("radar_lcd_scl", "LCD SCL to A5",
            RADAR_A5, ref("radar_lcd", "scl"));
    private static final ReferenceNet RADAR_BUZZER = net("radar_buzzer_signal", "Buzzer to pin 2",
            RADAR_D2, ref("radar_buzzer", "positive"));
    private static final ReferenceNet RADAR_RED_DRIVE = net("radar_red_drive", "Red LED to pin 3",
            RADAR_D3, ref("radar_red_led", "anode"));
    private static final ReferenceNet RADAR_RED_RETURN = net("radar_red_return", "Red LED through resistor",
            ref("radar_red_led", "cathode"), ref("red_resistor", "a"));
    private static final ReferenceNet RADAR_GREEN_DRIVE = net("radar_green_drive", "Green LED to pin 4",
            RADAR_D4, ref("radar_green_led", "anode"));
    private static final ReferenceNet RADAR_GREEN_RETURN = net("radar_green_return", "Green LED through resistor",
            ref("radar_green_led", "cathode"), ref("green_resistor", "a"));

    private static final CircuitDefinition ULTRASONIC_RADAR = new CircuitDefinition(
            "arduino-ultrasonic-radar",
            "Ultrasonic Radar",
            "Build a scanning distance alarm with an ultrasonic sensor, servo, LCD, buzzer, and status LEDs.",
            "Advanced",
            "45–60 min",
            Arrays.asList("Arduino UNO R4 Minima or WiFi", "USB Type-C cable", "Breadboard",
                    "Ultrasonic sensor module", "Digital micro servo", "I2C LCD 1602",
                    "Passive buzzer", "1 red LED and 1 green LED", "2 x 1 kΩ resistors",
                    "Several jumper wires", "Optional sensor-to-servo mount",
                    "Arduino IDE with Servo and LiquidCrystal I2C libraries"),
            Arrays.asList(
                    component("radar_arduino", "MICROCONTROLLER", "Arduino UNO R4",
                            terminal("5v", "5V", TerminalDefinition.Polarity.POSITIVE), terminal("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE),
                            terminal("d2", "Digital pin 2", TerminalDefinition.Polarity.NONE), terminal("d3", "Digital pin 3", TerminalDefinition.Polarity.NONE),
                            terminal("d4", "Digital pin 4", TerminalDefinition.Polarity.NONE), terminal("d10", "Digital pin 10", TerminalDefinition.Polarity.NONE),
                            terminal("d11", "Digital pin 11", TerminalDefinition.Polarity.NONE), terminal("d12", "Digital pin 12", TerminalDefinition.Polarity.NONE),
                            terminal("a4", "A4 / SDA", TerminalDefinition.Polarity.NONE), terminal("a5", "A5 / SCL", TerminalDefinition.Polarity.NONE)),
                    component("ultrasonic", "ULTRASONIC_SENSOR", "Ultrasonic sensor",
                            terminal("vcc", "VCC", TerminalDefinition.Polarity.POSITIVE), terminal("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE),
                            terminal("trig", "Trig", TerminalDefinition.Polarity.NONE), terminal("echo", "Echo", TerminalDefinition.Polarity.NONE)),
                    component("radar_servo", "SERVO", "Digital servo",
                            terminal("vcc", "VCC", TerminalDefinition.Polarity.POSITIVE), terminal("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE),
                            terminal("signal", "Signal", TerminalDefinition.Polarity.NONE)),
                    component("radar_lcd", "LCD_1602_I2C", "I2C LCD 1602",
                            terminal("vcc", "VCC", TerminalDefinition.Polarity.POSITIVE), terminal("gnd", "GND", TerminalDefinition.Polarity.NEGATIVE),
                            terminal("sda", "SDA", TerminalDefinition.Polarity.NONE), terminal("scl", "SCL", TerminalDefinition.Polarity.NONE)),
                    component("radar_buzzer", "PASSIVE_BUZZER", "Passive buzzer",
                            terminal("positive", "Positive", TerminalDefinition.Polarity.POSITIVE), terminal("negative", "Negative", TerminalDefinition.Polarity.NEGATIVE)),
                    led("radar_red_led", "Red warning LED"), led("radar_green_led", "Green safe LED"),
                    resistor("red_resistor", "Red LED 1 kΩ resistor"), resistor("green_resistor", "Green LED 1 kΩ resistor")),
            Arrays.asList(RADAR_POWER, RADAR_GROUND, RADAR_TRIG, RADAR_ECHO, RADAR_SERVO,
                    RADAR_LCD_SDA, RADAR_LCD_SCL, RADAR_BUZZER, RADAR_RED_DRIVE,
                    RADAR_RED_RETURN, RADAR_GREEN_DRIVE, RADAR_GREEN_RETURN),
            requiredAll(RADAR_POWER, RADAR_GROUND, RADAR_TRIG, RADAR_ECHO, RADAR_SERVO,
                    RADAR_LCD_SDA, RADAR_LCD_SCL, RADAR_BUZZER, RADAR_RED_DRIVE,
                    RADAR_RED_RETURN, RADAR_GREEN_DRIVE, RADAR_GREEN_RETURN));

    private static final List<CircuitDefinition> CIRCUITS =
            Collections.unmodifiableList(Arrays.asList(LED_BUTTON, DINO_GAME, ULTRASONIC_RADAR));

    private CircuitCatalog() {}

    private static ReferenceNet net(String id, String label, TerminalRef... terminals) {
        return new ReferenceNet(id, label,
                new LinkedHashSet<>(Arrays.asList(terminals)));
    }

    private static ElectricalConstraint required(ReferenceNet net) {
        return new ElectricalConstraint("required_" + net.id,
                net.label + " connection", ElectricalConstraint.Type.REQUIRED_SAME_NET,
                net.terminals);
    }

    private static List<ElectricalConstraint> requiredAll(ReferenceNet... nets) {
        ElectricalConstraint[] constraints = new ElectricalConstraint[nets.length];
        for (int i = 0; i < nets.length; i++) constraints[i] = required(nets[i]);
        return Arrays.asList(constraints);
    }

    private static TerminalRef ref(String component, String terminal) {
        return TerminalRef.of(component, terminal);
    }

    private static TerminalDefinition terminal(String id, String label,
                                               TerminalDefinition.Polarity polarity) {
        return new TerminalDefinition(id, label, polarity);
    }

    private static ComponentDefinition component(String id, String type, String label,
                                                 TerminalDefinition... terminals) {
        return new ComponentDefinition(id, type, label, Arrays.asList(terminals));
    }

    private static ComponentDefinition led(String id, String label) {
        return component(id, "LED", label,
                terminal("anode", "Anode", TerminalDefinition.Polarity.POSITIVE),
                terminal("cathode", "Cathode", TerminalDefinition.Polarity.NEGATIVE));
    }

    private static ComponentDefinition resistor(String id, String label) {
        return component(id, "RESISTOR", label,
                terminal("a", "Terminal A", TerminalDefinition.Polarity.NONE),
                terminal("b", "Terminal B", TerminalDefinition.Polarity.NONE));
    }

    public static List<CircuitDefinition> all() {
        return CIRCUITS;
    }

    public static CircuitDefinition find(String id) {
        if (LED_MVP.id.equals(id)) return LED_MVP;
        for (CircuitDefinition circuit : CIRCUITS) {
            if (circuit.id.equals(id)) return circuit;
        }
        return null;
    }
}
