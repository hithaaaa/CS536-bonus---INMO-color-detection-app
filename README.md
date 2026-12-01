# INMO Scene Colors

- **BONUS-PartA** streams the rendered INMO Air2 app window over Wi-Fi to the Android mirror app. The computer displays the phone screen over USB with scrcpy.
- **Bonus-PartB** runs the original glasses color detector on the Air2 and shows up to five dominant swatches. Selecting a swatch on the glasses highlights connected regions of similar color. The phone and computer display the result.

## Build and install

Build with JDK 17, Android SDK Platform 35 and Build Tools 34.0.0. The demo commands assume ADB, Bash, and scrcpy 2.0 or newer are available, both devices are on the same reachable Wi-Fi network, and both appear in `adb devices` via USB.

```sh
cd android
./gradlew :glasses:assembleDebug :phone:assembleDebug
adb -s GLASSES_SERIAL install -r -g glasses/build/outputs/apk/debug/glasses-debug.apk
adb -s PHONE_SERIAL install -r phone/build/outputs/apk/debug/phone-debug.apk
cd ..
```

On Windows use `gradlew.bat` to build.

## Run the demo

Open **Scene Colors Mirror** on the phone to read the Wi-Fi IP, then run:

```sh
./scripts/demo.sh PHONE_SERIAL GLASSES_SERIAL PHONE_WIFI_IP
```

The glasses connect automatically. Keep both apps in the foreground. On the Air2 right touchpad, slide to focus a swatch and click to select it. If the optional boxes interfere with the demo, run the same command with `OUTLINES=false` before it. The palette and mirror still run.

[INMO Air2 user manual](https://fccid.io/m/72ba08ca6ded1b3438f39450bda8647196fb495b3a0615fff3436473bce67edf.pdf)

## Bonus-PartC

[Field-trial runner and recorded results](Bonus-PartC/README.md), including the 12 `pmu-pal3-crowded` runs.
