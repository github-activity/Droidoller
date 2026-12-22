# Set up other games and emulators

[Start the Wi-Fi DSU server on Android](dsu.md#start-the-server-on-android) for the DSU setups below. Use the phone’s IP address, UDP port **26760**, and **slot 0** wherever the client asks for them. The setup is the same whether the computer runs macOS, Windows, or Linux. Menu labels and supported inputs depend on the emulator version.

## Dolphin

1. Open **Controllers → Alternate Input Sources** in Dolphin. Enable **DSU Client**, then add the phone’s IP address and port.
2. Back in **Controllers**, choose your emulated controller and open **Configure**. For Wii games, for example, select **Emulated Wii Remote** for **Wii Remote 1**.
3. Select the device whose name begins with `DSUClient/`. Bind each in-game action by pressing its button on the phone or moving the assigned stick. Open **Play** in Droidoller while binding. If the game needs motion, enable **Native motion** under **Edit layout → Settings → Motion** on the phone, save the profile, and configure the motion inputs in Dolphin. [Dolphin setup screenshots](https://github.com/breeze2/dsu-controller-guides#run-with-dolphin)

## Cemu

1. Open **Input settings** and choose an emulated controller such as **Wii U GamePad**.
2. Use **+** next to the **Controller** picker. Select **DSUController** as the API, enter the phone’s IP and port, then select the controller that appears and click **Add**.
3. Map the buttons and both sticks. For games that need gyro, select **Use motion** in Cemu’s controller settings and **Native motion** on the phone. [Cemu setup screenshots](https://github.com/breeze2/dsu-controller-guides#run-with-cemu-20) · [Cemu DSU controller source](https://github.com/cemu-project/Cemu/blob/main/src/input/api/DSU/DSUController.cpp)

## Motion-only DSU in Ryujinx

Ryujinx uses Cemuhook for motion. Select a separate supported gamepad, keyboard, or virtual controller as the source of buttons and sticks. A phone in Droidoller’s **Wi-Fi DSU** mode can supply gyro to that player.

1. On the phone, select **Edit layout → Settings → Motion → Motion mode → Native motion**, save the profile, then start Wi-Fi DSU and keep Droidoller open in gameplay.
2. In Ryujinx’s input settings, enable **Motion**, open its configuration, and choose **Use CemuHook compatible motion** if available.
3. Enter the phone’s IP and port and set **Controller Slot** to **0**. Save and check the result in a game that uses motion. [Ryujinx motion setup screenshots](https://github.com/breeze2/dsu-controller-guides#run-with-ryujinx-on-windows) · [Ryujinx Cemuhook client source](https://github.com/alula/Ryujinx/blob/qlaunch/src/Ryujinx.Input/Motion/CemuHook/Client.cs)

For games that expect tilt to move a normal steering axis, choose **Tilt steering** in Droidoller, calibrate in your normal playing position, and bind the resulting stick axis in the game. This works with a full-input DSU client or with a gamepad connection, without requiring a motion-specific binding. [Tilt calibration](controller.md#motion-and-tilt-calibration)

## Regular games on Windows and Linux

On a compatible Android phone, start **Bluetooth** in Droidoller, make the phone discoverable, and pair it in the computer’s Bluetooth settings. In Droidoller, wait for **Bluetooth connected** and tap **Play**. Pick the controller in the game’s normal input settings and test the sticks and buttons. Some games only support a specific controller API or model, so check whether the game accepts generic Bluetooth HID gamepads. The phone’s Bluetooth name can differ from the controller name displayed by the game.

A game with a **DSU** or **Cemuhook** menu can connect over Wi-Fi using the phone’s address if that menu supports full controller input. A DSU option under **Motion** usually supplies gyro only. For ordinary gamepad input on a Mac, the [macOS guide](macos.md) covers direct Bluetooth and the virtual Xbox options.

## Test DSU without an emulator

Run the Python 3.10+ diagnostic client from the root of the Droidoller repository on the computer. Download and extract the repository via **Code → Download ZIP**, or clone it with Git. Start the server and enter **Play** on the phone. Replace the sample address with the phone’s IP from **Local connection**.

```sh
python3 tools/dsu_client.py --host 192.168.1.105 --port 26760 --slot 0 --duration 10
```

On Windows you can use `py -3` in place of `python3`. During the test, hold a button and move a stick for a second to see their values in the sampled output. A connected slot and incoming frames show that the route from the computer to the phone is working. A test with zero packets points back to the host address, port, network isolation, or local-network permissions. Packet timing describes the connection. Display and game input latency need a separate measurement.

For development without a phone, [run the local JVM test server](dsu.md#dsu-diagnostic-client) and point the same client at `127.0.0.1`.
