### Devices
```
~/Library/Android/sdk/platform-tools/adb devices
```
INMO Air 2: YM00DEC8P06371
OnePlus 12R: c1a1aa06
Port# for streaming: 8080

### Part A

#### Assignment compliance snapshot

The assignment originally names the INMO Air 2/Air 3, and the instructor approved the use of another smart-glasses model. The project therefore retains the original INMO Air 2 `BONUS-PartA` implementation and uses the RayNeo X3 Pro Camera2/H.264 implementation for the continued project and final demo.

Verified on 2026-11-13:

- `BONUS-PartA` exists on the GitHub remote and points to commit `0b3cb00`.
- The remote behaves as a private repository when accessed without credentials.
- A clean archive of the tag builds both `app-debug.apk` and `sender-debug.apk` successfully with the current Android SDK.
- The tagged sender publishes the Air 2 camera as 640x480 JPEG frames on port 8080; the tagged phone app receives `/frames` and displays it.
- The documented USB route is Air 2 → laptop ADB forward → phone ADB reverse, while Android Studio Running Devices mirrors the phone on the laptop.

Evidence still required before the final submission/demo:

- Preserve the instructor's device-substitution approval with the project records.
- Preserve the existing 90-second X3 Pro raw stream and its metadata as the one-minute-plus streaming evidence.
- Rehearse the final X3 Pro + Android phone + laptop flow and make the final demo commands match those devices. The Air 2 instructions below remain the reproducible record of the original `BONUS-PartA` milestone.

#### How to build
1. Move to directory
```
cd [path_to_project_directory]/BonusGlass
```
2. Build
```
./gradlew :app:assembleDebug :sender:assembleDebug
```
-> This generates 2 APKs:
   - app/build/outputs/apk/debug/app-debug.apk
   - sender/build/outputs/apk/debug/sender-debug.apk
4. Install Glass Camera on the Air 2
```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 install -r \
"/Users/goeumcha/BonusGlass/sender/build/outputs/apk/debug/sender-debug.apk"
```
5. Grant the camera permission:
```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell pm grant \
com.goeum.glass_sender android.permission.CAMERA
```

6. Install Glass Viewer on OnePlus (Android)
```
~/Library/Android/sdk/platform-tools/adb \
-s c1a1aa06 install -r \
"/Users/goeumcha/BonusGlass/app/build/outputs/apk/debug/app-debug.apk"
```

7. Reset USB connection(s)
```
   ~/Library/Android/sdk/platform-tools/adb \
  -s YM00DEC8P06371 forward --remove-all

   ~/Library/Android/sdk/platform-tools/adb \
  -s c1a1aa06 reverse --remove-all
```

### How to start the USB streaming demo

1. Confirm that both devices are connected:

```
~/Library/Android/sdk/platform-tools/adb devices
```

2. Remove old USB port mappings:

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 forward --remove-all
```

```
~/Library/Android/sdk/platform-tools/adb \
-s c1a1aa06 reverse --remove-all
```

3. Connect the Air 2 streaming port to the laptop:

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 forward tcp:8080 tcp:8080
```

4. Connect the OnePlus streaming port to the laptop:

```
~/Library/Android/sdk/platform-tools/adb \
-s c1a1aa06 reverse tcp:8080 tcp:8080
```

```
INMO Air 2 :8080
| ADB forward
v
Laptop :8080
| ADB reverse
v
OnePlus :8080
```

5. Restart Glass Camera on the Air 2:

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell am force-stop \
com.goeum.glass_sender
```

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell am start \
-n com.goeum.glass_sender/.MainActivity
```

6. Restart Glass Viewer on the OnePlus:

```
~/Library/Android/sdk/platform-tools/adb \
-s c1a1aa06 shell am force-stop \
com.goeum.bonusglass
```

```
~/Library/Android/sdk/platform-tools/adb \
-s c1a1aa06 shell am start \
-n com.goeum.bonusglass/.MainActivity
```

7. Enter this endpoint in Glass Viewer and tap **Connect**:

```
http://127.0.0.1:8080/frames
```

   Reinstalling with `install -r` preserves the previously entered endpoint. If
   an old port is displayed, replace it with `8080`.

8. Open the laptop preview in a browser:

```
http://127.0.0.1:8080/
```

9. Display the OnePlus application on the laptop:

```
Android Studio
> View
> Tool Windows
> Running Devices
> OnePlus 12R
```

### Direct Wi-Fi connection

This is the wireless setup used for the Part A demonstration. Port `5555` is
used for wireless ADB control of the Air 2. Port `8080` is used for the camera
stream. The Air 2 is disconnected from USB after wireless ADB is enabled, while
the OnePlus remains connected to the laptop for screen mirroring.

1. Connect both devices by USB and confirm that they are available:

   ```
   ~/Library/Android/sdk/platform-tools/adb devices
   ```

2. Remove the USB streaming mappings so the stream cannot accidentally use the
   laptop relay:

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s YM00DEC8P06371 forward --remove-all
   ```

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s c1a1aa06 reverse --remove-all
   ```

3. Confirm that the laptop, Air 2, and OnePlus are connected to the same Wi-Fi
   network.

4. Find the Air 2 Wi-Fi address:

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s YM00DEC8P06371 shell ip addr show wlan0
   ```

   If the output contains `inet 192.168.16.21/21`, the Air 2 address is
   `192.168.16.21`.

5. Enable wireless ADB on the Air 2 while its USB cable is still connected:

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s YM00DEC8P06371 tcpip 5555
   ```

   The expected output is:

   ```
   restarting in TCP mode port: 5555
   ```

6. Connect the laptop to the Air 2 over Wi-Fi. Replace the example IP if it is
   different:

   ```
   ~/Library/Android/sdk/platform-tools/adb connect 192.168.16.21:5555
   ```

   The expected output is:

   ```
   connected to 192.168.16.21:5555
   ```

7. Confirm that the wireless Air 2 connection appears:

   ```
   ~/Library/Android/sdk/platform-tools/adb devices
   ```

   The list should include:

   ```
   192.168.16.21:5555    device
   c1a1aa06              device
   ```

8. Unplug only the Air 2 USB cable. Keep the OnePlus connected to the laptop.
   Run `adb devices` again and confirm that `192.168.16.21:5555` remains.

9. Test whether the OnePlus can reach the Air 2 over Wi-Fi:

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s c1a1aa06 shell ping -c 3 192.168.16.21
   ```

   `3 received` indicates that direct communication works. `100% packet loss`
   or `Destination Host Unreachable` usually means that the Wi-Fi network
   blocks communication between connected devices.

10. Restart Glass Camera through wireless ADB:

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s 192.168.16.21:5555 shell am force-stop \
   com.goeum.glass_sender
   ```

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s 192.168.16.21:5555 shell am start \
   -n com.goeum.glass_sender/.MainActivity
   ```

11. Open the Air 2 preview in the OnePlus browser to test the server:

   ```
   ~/Library/Android/sdk/platform-tools/adb \
   -s c1a1aa06 shell am start \
   -a android.intent.action.VIEW \
   -d "http://192.168.16.21:8080/"
   ```

12. Enter the direct endpoint in Glass Viewer and tap **Connect**:

   ```
   http://192.168.16.21:8080/frames
   ```

13. Display Glass Viewer on the laptop with Android Studio Running Devices.

Replace `192.168.16.21` in every command if the Air 2 receives a different IP
address. Some home/campus networks isolate connected devices. Use the USB
route when direct Wi-Fi is unavailable.

The final wireless structure is:

```
Laptop --ADB control :5555--> Air 2
Air 2 --video stream :8080--> OnePlus Glass Viewer
OnePlus --USB screen mirroring--> Laptop
```


## INMO Air 2 instructions

### Check the battery

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell dumpsys battery
```

`level` is the battery percentage. `USB powered: true` means that USB power is
detected, but an unpowered hub may still supply less power than the camera uses.

### Check the shutdown reason

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell getprop sys.boot.reason
```

### Wake the display

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell input keyevent 224
```

### Read application logs

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 logcat -d -t 300 \
-s GlassSender:V AndroidRuntime:E
```

## Reconnect after a USB interruption

USB port mappings can disappear when either cable disconnects. Recreate them:

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 forward tcp:8080 tcp:8080
```

```
~/Library/Android/sdk/platform-tools/adb \
-s c1a1aa06 reverse tcp:8080 tcp:8080
```

Then tap **Disconnect**, verify the endpoint, and tap **Connect** again.


### INMO AIR 2 instructions
- How to check reasons when shutdown: ~/Library/Android/sdk/platform-tools/adb \
  -s YM00DEC8P06371 shell getprop sys.boot.reason





### References

- Official: https://support.inmoxr.com/go2/guides/development/](https://support.inmoxr.com/air2/guides/developer-mode/
- Semi-official document?: https://gitee.com/inmolens/docs/blob/master/README.en.md#inmo-air2-sdk
- Unity example (SDK-based sample): https://gitee.com/inmolens/inmo-sdk-sample-unity/tree/master


