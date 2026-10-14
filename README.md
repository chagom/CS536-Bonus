### Devices
```
~/Library/Android/sdk/platform-tools/adb devices
```
INMO Air 2: YM00DEC8P06371
OnePlus 12R: c1a1aa06
Port# for streaming: 8080

### Part A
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
~/Library/Android/sdk/platform-tools/adb -s YM00DEC8P06371 shell pm grant com.goeum.glass_sender
android.permission.CAMERA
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

If the Air 2 and OnePlus can communicate on the same Wi-Fi network, find the Air
2 address:

```
~/Library/Android/sdk/platform-tools/adb \
-s YM00DEC8P06371 shell ip addr show wlan0
```

For example, if the Air 2 address is `192.168.16.21`, enter this in Glass Viewer:

```
http://192.168.16.21:8080/frames
```

The IP address can change. Some campus networks block communication between
connected devices; use the USB route when direct Wi-Fi is unavailable.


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


