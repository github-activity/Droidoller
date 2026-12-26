# Verification and limitations

## Bluetooth restart after forgetting a host

The reconnect regression tests cover a previously connected host that Android still lists as connected after it was forgotten. HID startup rejects that link and reaches Ready for pairing when no eligible host is left. The tests also cover an already connected valid host and an automatic connection that starts during registration. Reproducing Android's Bluetooth callbacks on a physical phone and Mac remains a separate check.

## Bluetooth mouse and keyboard reports

The JVM tests cover relative aim movement and pointer ownership, simultaneous gamepad input, click and key release, and desktop profile round trips. The Linux `hid-tools` decoder independently read the composite descriptor and decoded reports with a held left click, X/Y movement of +300/−150, Shift+W, and neutral releases. The mouse application collection comes before the Switch gamepad collection because Apple's HID event driver tries to classify X/Y as game controller axes before parsing relative pointer axes. A regression test checks this order and preserves the gamepad descriptor bytes. Physical Bluetooth pairing, cursor movement on macOS, and mouse input inside Switch games still need host testing. [Apple IOHIDEventDriver source](https://github.com/apple-oss-distributions/IOHIDFamily/blob/main/IOHIDFamily/IOHIDEventDriver.cpp#L2118)

## Linux gyro replay

The Linux test ran the **Outer Base** demo level in Yamagi Quake II 8.60. A local Unix socket substituted for the Bluetooth transport so SDL 2.32.10 could negotiate the Switch input mode and read the production encoder's HID reports. The game logged its camera angles while processing SDL's normal gyro events. With in-game filtering disabled and sensitivity at 1×, Quake II read 30.03°/s on each axis from a 30°/s input.

In a separate replay, the gyro stopped delivering samples after roughly 12° of physical rotation. The old encoder cleared the entire IMU report when the samples expired. SDL discarded those reports and the camera turned about 72° before the sensor feed resumed two seconds later. The updated encoder reports zero angular velocity with the last acceleration, bringing the camera to rest at about 12° in the same scenario.

In-game filtering also affected slow movement. For a 1.2° synthetic pitch, Yamagi's default gyro settings moved the camera about 0.56°. The 1× replay with in-game smoothing and tightening disabled moved it about 1.26°. These figures describe the Linux game's gyro path. Physical phone sensors, Android Bluetooth transport, macOS, and the Switch version of Quake II require separate testing. [Yamagi Quake II](https://github.com/yquake2/yquake2/tree/QUAKE2_8_60) · [SDL Switch HID driver](https://github.com/libsdl-org/SDL/blob/release-2.32.10/src/joystick/hidapi/SDL_hidapi_switch.c)

## Earlier checks

The Bluetooth reconnect update adds JVM coverage for recent-host order, unpaired devices, the reconnect toggle and retry limits. App switching, lock-screen recovery and host reconnection still need physical Android and host testing.

Version 1.4.3 introduced the playback now called Immersive. JVM tests cover sustained quiet rumble, repeated weak peaks, stop and release behavior, Bluetooth motor mixing, and persistence of the playback selection.

Version 1.4.1 fixes dropped touchscreen taps when a physical volume key and a touchscreen button share the same mapping. Regression tests cover individual short taps, quick alternation in both directions, overlapping holds, cancellation, and taps on the drawn edge of wide buttons. The UDP integration test verifies two separate CRC-checked L presses when a volume tap is followed immediately by a touchscreen tap at 60 Hz.

Version 1.4.2 adds peak retention, quiet-effect gain, and rumble diagnostics. The JVM suite tests short pulses, release timing, amplitude limits, and UDP peak retention. Version 1.4.0 adds experimental Bluetooth HID and Switch-format game rumble. Tests cover both HID input formats, descriptor lengths, initialization replies, malformed packets, vibration enable and stop, and Bluetooth settings persistence.

Version 1.3.2 routes mapped volume keys before the focused view, sends hardware key edges promptly, and protects short taps from falling between packets. It keeps volume buttons held if Android cancels a separate touchscreen gesture. The touch haptic slider now increases pulse duration at higher settings. The 59 automated tests include a CRC-checked UDP test for a brief L tap at 60 Hz and regressions for normal release, repeated keys, and touch cancellation.

Version 1.3.3 adds immediate fixed-stick pickup, a wider floating-stick reach, and configurable haptic signatures. The 62 automated tests cover rim pickup, floating origin, independent release, and haptic profile migration. Stick feel and vibration strength depend on the phone and have not been measured on physical hardware.

Version 1.3 adds adjustable square snapping, pinch resizing, face-button rollover and optional DSU game rumble. Version 1.3.1 uses the final lift coordinates to finish editor drags and pinches. The automated suite covers button overlap, independent finger releases, D-pad diagonals, edge-safe snapping and settings persistence. Independent wire fixtures and UDP tests verify motor discovery, subscription matching, explicit stop, command timeout and server shutdown.

The signed 1.3.1 APK upgraded 1.3.0 on an Android 15 emulator. A drag with different move and lift coordinates landed on the grid line nearest the lift. A two-finger pinch resized the selected control on that same canvas. The Android loopback client verified the A, A+B and B transitions from one rolling thumb while another held steering, followed by neutral on release. It validated 255 DSU frames for that gesture.

The 1.2.0 debug and signed release builds passed 46 JVM tests and Android lint reported zero errors. The new input tests cover holding the original button while entering and leaving other buttons, independent pressure and release for two fingers, steering during a swipe, macro isolation, and saving the option per profile.

On an Android 15 emulator, Edit, Test, and gameplay used the same controller bounds. After enabling and saving Swipe buttons in the editor, an injected two-finger gesture held steering and A, slid onto B and then R, released the buttons, and finally centered steering. The Android loopback client validated the resulting transitions across 293 DSU frames. After exiting gameplay, the Play preview visibly highlighted A while held.

Version 1.1.1 fixes stick capture around the edge of a touch target and preserves active touches through harmless layout changes. It handles Android palm rejection for individual fingers and prevents a non-owning combined stick from clearing the active stick’s output when it returns to center. Diagnostics shows missed scheduling ticks and the longest gap between successful sends since server start. These figures describe the device’s UDP sender. The Python client measures packet arrivals.

For 1.1.1, the debug and optimized release APKs built, all 40 JVM tests passed, and Android lint reported zero errors. Two concurrent Python clients each received 1,247 valid packets in ten seconds at a configured 125 Hz over JVM loopback, with zero counter gaps, reordered packets, or duplicates. The JVM suite also verifies that the same client endpoint can rejoin after expiry and continue receiving increasing packet numbers.

The signed 1.1.1 APK installed over 1.1.0 on an Android 15 emulator. An injected two-finger gesture began just outside the left stick, slid into it, and held A with the second finger. Android loopback received 187 CRC-checked DSU frames covering left and right steering while A was held, continued steering after A was lifted, and neutral after the stick was released. System UI interruptions prevented a valid side-by-side gesture recording on 1.1.0.

The debug and unsigned optimized release APKs built successfully. The debug APK’s signature verified, all 35 JVM tests passed, and Android lint reported zero errors. The JVM suite uses fixed wire fixtures generated from the protocol layout with Python `struct` and `zlib`, plus real UDP sockets for discovery, streaming, concurrent subscribers, timeout and shutdown checks. It also covers pointer cancellation, source aggregation, analog ownership, profile migrations, and macro tap and hold timing. Version 1.0.1 fixes a crash while saving profiles and settings. Version 1.0.2 restores readable text on dark backgrounds, improves controls and compact layouts, and includes contrast regression tests. Version 1.1.0 adds button macros with a holdable final output. A loopback DSU client verified ordered R and A packets, the release between them, and pressure data for both tap and hold. The signed 1.1.0 APK was also installed over 1.0.2 on an Android 15 emulator. An R → A macro configured in the editor produced a short A tap and a held A signal which cleared on release in the received DSU stream. The JVM persistence tests now use Android’s JSON API to check the same calls the app makes on a phone.

The independent Python client received and decoded the expected DSU data across all five rates in four-second JVM loopback runs.

| Configured Hz | Measured Hz | Inter-arrival SD | Counter gaps |
| ---: | ---: | ---: | ---: |
| 60 | 60.03 | 3.191 ms | 0 |
| 100 | 99.59 | 2.923 ms | 0 |
| 125 | 124.54 | 2.266 ms | 0 |
| 200 | 197.85 | 1.412 ms | 0 |
| 250 | 248.78 | 0.929 ms | 0 |

A separate run during release compilation measured 51.74 Hz at a 60 Hz setting, with zero counter gaps. The scheduler skips overdue ticks under load. These measurements describe the host UDP stream.

The cloud Android 17 emulator initially failed its free-disk check. It later started in software mode, but Android’s system process restarted during boot because the system image reported an invalid Advanced Protection feature flag. The package manager could not complete APK installation on that image. The signed 1.0.2 build installed on an Android 15 emulator, where the Play, Profiles, Network and Controller screens were opened and their text was inspected. To reproduce an Android smoke test on a workstation, boot an Android 17 device in Android Studio Device Manager and install the APK with `adb install -r app/build/outputs/apk/debug/app-debug.apk`. Grant Nearby devices when prompted, open the app and start the server. Forward the emulator’s UDP port using `adb emu redir add udp:26760:26760`, then run the Python client against `127.0.0.1`. In Combined racing, hold a diagonal, hold Drift or Item with another touch, and verify in the client that both axes and the independent button appear. Release the owning stick, then leave gameplay and check that the released inputs return to neutral.

- A user reported that Bluetooth input and rumble worked with Astris through OpenJoystickDriver. Compatibility across Mac and Android models, Astris split-screen behavior, battery life and end-to-end latency still need independent device testing.
- Native gyro requires a gyroscope. Tilt steering requires a rotation-vector or fused gravity sensor, and its neutral reference requires an upright hold.
- Standard gamepad data sets the two DSU touch contacts inactive. Rumble uses a single phone vibrator. Direct playback uses the strongest incoming motor level. Immersive Bluetooth playback combines the energy from both motors and frequency bands.
- Android can reserve system gestures and can ignore an app’s landscape request on large displays. The UI uses safe display insets and normalized control positions.
