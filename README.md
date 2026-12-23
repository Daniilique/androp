# Androp

Send files from an Android phone to a Google TV / Android TV box over Wi-Fi.

- `tv/` – the TV app. Shows a QR code, receives files into `Download/Androp`, and lists them (OK opens, long-press deletes).
- `phone/` – the phone app. Scan the TV's code once, then use **Share → Send to TV** from any app.

<p align="center">
  <img src="docs/tv-screen.png" alt="Androp on a TV: the pairing QR code on the left, the files received from the phone on the right" width="860">
</p>

<p align="center">
  <img src="docs/phone-screens.png" alt="Androp on a phone: Send to TV in the Android share sheet, and the app sending the second of three files to the paired TV" width="560">
  <br>
  <sub>On the phone: <b>Share → Send to TV</b> from any app, and the transfer's progress in Androp.</sub>
</p>

## Build & install

```sh
./gradlew assembleDebug
adb -s <tv>    install tv/build/outputs/apk/debug/tv-debug.apk
adb -s <phone> install phone/build/outputs/apk/debug/phone-debug.apk
```

To install on the TV over Wi-Fi: enable Developer options (Settings → System → About → tap *Android TV OS build* 7×),
turn on USB/Network debugging, then `adb connect <tv-ip>` (Google TV 12+ uses Wireless debugging pairing: `adb pair`).

## How it works

The TV runs a small HTTP server (port 8765, or a free one) in a foreground service that also starts at boot.
The QR code holds `androp://pair?h=<ip>&p=<port>&t=<token>&id=<tv-id>&n=<name>`. Every request must carry
`X-Androp-Token`; "New pairing code" on the TV issues a new token and unpairs all phones.
The TV also announces itself over mDNS (`_androp._tcp`), so the phone finds it again if its IP changes.

```sh
curl -H "X-Androp-Token: $T" -H "X-File-Name: movie.mp4" --data-binary @movie.mp4 http://<tv>:8765/upload
```
