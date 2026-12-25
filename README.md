# Droidoller

**Droidoller turns your Android phone into a customizable multitouch gamepad with Bluetooth and full-input Wi-Fi DSU.** Steer and accelerate or brake with one analog stick, hold **A** while sliding onto **R**, or build a button sequence that holds its final input until you lift your thumb. Feel game rumble from compatible hosts and tune the touch feedback for individual buttons. Gameplay and layout editing work offline and store your profiles on the phone.

## Features

- **A full multitouch gamepad.** Combine both sticks, a diagonal-capable D-pad, face buttons, shoulders, triggers, stick clicks and menu buttons. Assign volume keys to buttons separately in each profile and use them alongside touch input. Brief taps stay visible to the host, and DSU buttons can use touch pressure where supported. [Button mappings](docs/controller.md#button-mappings) · [Volume keys](docs/controller.md#volume-buttons-and-touch-haptics)
- **Hold, swipe, or roll across buttons.** Hold the first button as you slide onto a second, roll between face buttons with one thumb, or use direct press. Other fingers keep their inputs as you move. [Button gestures](docs/controller.md#button-gestures)
- **Tap to hold.** Latch a button such as **L** to trail an item while you steer. Tap it again or press a regular button mapped to the same input to release it. [Tap to hold](docs/controller.md#tap-to-hold)
- **Button macros that can hold their final input.** Put up to eight outputs on a touchscreen button, with adjustable tap length. Tap to play the sequence once, or hold to keep the final output down. For example, tap **R** then hold **A** with one touch. [Button macros](docs/controller.md#button-macros)
- **Combined analog racing.** Use diagonal movement to steer while applying proportional throttle or brake. The **Combined racing** preset uses one stick. If you add a second stick to the combined group, a deliberate movement switches control and releasing it falls back to the stick you’re still holding. [Combined joystick mode](docs/controller.md#combined-joystick-mode)
- **Independent stick tuning.** Route each touchscreen axis to any logical stick axis. Set X and Y inversion separately, and adjust gain, deadzone, response curve, radius and travel. Choose a fixed or floating center and circular or square movement. [Joystick settings and pickup](docs/controller.md#stick-pickup)
- **Mouse aim, clicks and keyboard keys over Bluetooth.** Drag in an outlined left or right aim area while another finger uses the gamepad. Map individual buttons to mouse clicks or keyboard keys for hosts that accept them. [Mouse aim and keyboard buttons](docs/controller.md#mouse-aim-and-keyboard-buttons)
- **A visual layout editor with a playable preview.** Drag to move controls and pinch to resize them. Snap to an adjustable grid, mirror for left-handed play, and undo or redo edits. Add, duplicate, hide or remove controls, then set their mappings, labels, colors and opacity. Test unsaved changes on the same game-sized canvas. [Layout editing](docs/controller.md#layout-editing)
- **Four editable presets and portable profiles.** Start with **Mario Kart** by default, or choose **Standard gamepad**, **Combined racing** or **Tilt steering**. Start from scratch, copy a layout, or find a community profile. Share layouts, mappings and macros as versioned JSON. [Controller profiles](docs/controller.md#controller-profiles)
- **First-play guides for custom layouts.** Add a short description to any control. New players can see which button performs each action on the actual layout, then reopen the guide from gameplay. [Control guide](docs/controller.md#first-play-control-guide)
- **Tilt steering and native motion.** Map phone tilt to a stick axis over Bluetooth or Wi-Fi, or send gyroscope and accelerometer data over Wi-Fi DSU or Switch-style Bluetooth HID to compatible hosts. Calibrate and tune tilt steering per profile. [Motion and tilt calibration](docs/controller.md#motion-and-tilt-calibration)
- **Game rumble and distinct touch haptics.** Compatible Bluetooth hosts and clients using the optional DSU rumble extension can drive the phone’s vibration motor. Choose **Immersive** or **Direct** rumble playback and try different click patterns for individual buttons. Game rumble starts at **100%** and touch haptics at **50%**, with separate controls. [Game rumble](docs/controller.md#game-rumble) · [Touch haptics](docs/controller.md#volume-buttons-and-touch-haptics)
- **Tactile analog sticks.** Choose which stick movements give a click or bump, tune their feel and intensity, and optionally flash the center when your thumb returns to neutral. [Stick feedback](docs/controller.md#stick-feedback)
- **Bluetooth reconnect and local Wi-Fi multiplayer.** Bluetooth HID remembers recent hosts and can reconnect on start or resume. Wi-Fi DSU provides a copyable IP address and port, supports multiple subscribed clients, and offers **60, 100, 125, 200 or 250 Hz** updates. Each phone can be a separate player on the same network. [Bluetooth setup](docs/macos.md#direct-bluetooth-gamepad) · [Wi-Fi DSU setup](docs/dsu.md)
- **Fullscreen and live diagnostics.** Droidoller opens fullscreen by default. To show Android’s system bars, turn off **Fullscreen** under **Settings → Controller → Haptics and appearance**. The landscape controller keeps the screen awake and offers adjustable brightness and press animations. Inspect touchscreen and mapped inputs, motion, stick ownership, rumble reports, DSU packet counts and measured send rate. The Python DSU client can also measure receive timing, jitter and packet gaps. [Diagnostics](docs/dsu.md#diagnostics) · [Python DSU client](docs/dsu.md#dsu-diagnostic-client)

![Droidoller’s landscape touchscreen gamepad](docs/screenshots/gameplay.png)

## Install

Download the signed APK from [GitHub Releases](https://github.com/github-activity/Droidoller/releases). For development builds, download **Droidoller-debug** from a successful [Android workflow run](https://github.com/github-activity/Droidoller/actions/workflows/android.yml) and extract the APK. GitHub may ask you to sign in. Debug builds use a different Android signing key from published releases.

Droidoller supports Android 8.0 and later. Bluetooth gamepad mode needs Android 9 or later and support for Bluetooth HID Device on the phone. Bluetooth is the default where supported. If you’re moving from a build older than 1.4.4, export your layouts from the earlier app and import them under **Profiles**.

## Choose one of three connection methods

### 1. Direct Bluetooth gamepad

Use this with a game or runtime that accepts Droidoller as a Bluetooth HID controller. It works well with NX2Apple on macOS, based on reported use. Similar hosts that accept Bluetooth HID gamepads can use the same setup. [NX2Apple](https://github.com/LNPANDY/NX2Apple)

1. On the phone, open **Play → Bluetooth → Manage** and tap **Start Bluetooth**. Allow **Nearby devices** if asked, then choose **Pair new device**.
2. Pair the phone in the other device’s Bluetooth settings. If Droidoller still shows the device picker after pairing, choose the device there.
3. Once Droidoller shows the connected device, tap **Play** and select the controller in the game or runtime. Open **Manage** to switch to another device.

[Direct Bluetooth setup on macOS](docs/macos.md#direct-bluetooth-gamepad) · [Windows and Linux](docs/other-hosts.md#regular-games-on-windows-and-linux)

### 2. Bluetooth + OpenJoystickDriver on macOS

Use this when the phone pairs but the game’s controller list expects a controller model it recognizes. OpenJoystickDriver presents Droidoller as a virtual Xbox controller. The input setup runs through the Mac app’s UI.

1. Pair Droidoller over Bluetooth and open the latest **OpenJoystickDriver**. Select the phone under **Controllers**.
2. Choose **Xbox Wireless Controller** as the virtual gamepad kind, or leave it on **Automatic** if it already picks Xbox. In the game, select the virtual Xbox controller.
3. For games that send rumble, the Droidoller rumble mod forwards the effect over Bluetooth.

[Latest OpenJoystickDriver](https://gitlab.com/xte/openjoystickdriver/OpenJoystickDriver/-/releases/permalink/latest) · [Full setup and rumble](docs/macos.md#bluetooth-with-openjoystickdriver)

### 3. Wi-Fi DSU

Use this when your emulator accepts full DSU controller input, as in Cemu, Dolphin and supported Astris builds. Put the phone and computer on the same local network, select **Wi-Fi DSU** in Droidoller and tap **Start server** or **Start & play**. In the emulator, enter the phone’s shown IP address, UDP port **26760** by default, and **slot 0** if requested. Each phone has its own IP, so two players can both use port 26760 and slot 0.

[Wi-Fi DSU setup and troubleshooting](docs/dsu.md) · [Emulator settings](docs/other-hosts.md) · [Astris example](docs/macos.md#astris-over-wi-fi-dsu)

**On a Mac, try Game Mode in fullscreen.** It doubles Bluetooth controller polling and lowers audio latency. If the frame rate drops after a few minutes, switch Game Mode off. NX2Apple documents that some Macs can hold the GPU at a low clock in that mode. [Game Mode setup](docs/macos.md#macos-game-mode)

## Set up your controller

![Droidoller’s Play screen with connection controls and an interactive profile preview](docs/screenshots/play.png)

Tap the **Active profile** name on **Play** to browse built-in, personal, and community layouts. Tap **+** to create a profile, **Rename** to edit its name and description, or the magnifying glass to filter the list. You can try the active layout in the interactive preview on **Play**. Open **Edit layout** to customize buttons and volume keys, or use the editor’s **Settings → Motion** tab to configure tilt. Use **Settings → Controller** to adjust game rumble and touch haptics.

- [Profiles, button gestures, macros, combined racing sticks and tilt calibration](docs/controller.md)
- [Other connection methods, including the Wi-Fi virtual gamepad bridge and SDL mapping](docs/macos.md#other-macos-methods)
- [DSU diagnostics](docs/dsu.md#diagnostics) · [Building and testing](docs/development.md) · [Maintainer release setup](docs/releasing.md)
- [Compatibility and verification](docs/verification.md) · [Protocol and third-party references](docs/references.md) · [MIT License](LICENSE)
