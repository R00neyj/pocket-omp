# omp helper (test)

Feasibility spike: one app of ours in place of Shizuku + Agent-VScreen.

    ./gradlew.bat :helper:assembleDebug --console=plain
    adb install -r helper/build/outputs/apk/debug/helper-debug.apk

## Server alone (from adb shell, no pairing)

Interactive:

    adb shell
    CLASSPATH=$(pm path sh.omp.helper | cut -d: -f2) app_process / sh.omp.helper.server.Main serve

Scripted, from Git Bash:

    printf 'state\nopen com.google.android.calculator\ntop\ndump\nshot /data/local/tmp/omp.jpg\nstate\nclose\nquit\n' |
      adb shell -T 'CLASSPATH=$(pm path sh.omp.helper | cut -d: -f2) app_process / sh.omp.helper.server.Main'
    MSYS_NO_PATHCONV=1 adb pull /data/local/tmp/omp.jpg

Arguments after `Main` other than `serve` run as one command and exit; only `state` is useful that way,
since the display ends with the process.

| command | |
|---|---|
| `open <package> [w h dpi]` | creates the display (1080 1920 420) if there is none, starts the app on it |
| `tap x y`, `swipe x1 y1 x2 y2` | display pixels |
| `key back` | any `KEYCODE_*` name |
| `text <rest of line>` | ASCII as key events; anything else (Hangul) through the clipboard and a paste key |
| `shot [/data/local/tmp/x.jpg]` | JPEG of the newest frame, base64 without a path; `ageMs` is its age |
| `dump` | visible elements of the display; nothing from password fields |
| `top`, `state`, `close`, `quit` | |

`text` with non-ASCII replaces the clipboard for half a second and then restores it; keyboard clipboard
histories may still record it. Input goes to the focused field, so `tap` the field first.

## App

1. Turn on wireless debugging (developer options; needs Wi-Fi). Allow the app's notification and, on
   Android 17, local network permissions.
2. Pair, either "Pair from a notification" (open "Pair device with pairing code", pull the shade down, reply
   with the code; the port is found by mDNS), or in split screen type the code and press "Pair".
3. "Connect and start server" (port empty: mDNS). Then the buttons.

The key is in the app's private files. Log: `adb logcat -s HELPER`.

## Where things came from

See `NOTICE`. From scrcpy: the shell-process setup (`Workarounds`, `FakeContext`), display flags, activity
start and input injection. From libadb-android: the adb protocol and pairing. The rest is ours. `dump` uses
`UiAutomation` like `uiautomator`, but without suppressing accessibility services; only one UiAutomation
client can exist at a time, so it fails while another (uiautomator, a UI test) is connected.
