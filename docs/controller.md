# Controller guide

Choose and customize profiles, then tune how the controller responds while you play.

## Controller profiles

| Preset | Layout |
| --- | --- |
| Mario Kart (default) | Left stick, face buttons, D-pad, drift, and an item button mapped to Volume Up. **Hold** latches the item button. |
| Standard gamepad | Independent left and right sticks, D-pad, Nintendo face buttons, shoulders, triggers, plus/minus, stick clicks, Home and Capture. |
| Combined racing | One right-side stick for proportional steering and throttle or brake, with drift and item buttons on the left. |
| Tilt steering | Phone tilt for steering, with touchscreen accelerate, brake, drift, item, rear-view and pause. |

Tap **+** next to **Controller profiles** to start from scratch or copy an existing profile. The editor opens so you can place and map controls. Use **Rename** to edit the name and add or clear a short description. Descriptions appear in the profile list and travel with exported layouts. You can also duplicate, reset or delete profiles. **Restore missing presets** adds built-ins you previously deleted. Each profile remembers its controls, appearance, axis routing and motion settings.

### Community profiles

**Profiles** shows built-in layouts first, followed by **Your profiles** and **Community**. Personal and community profiles show their descriptions in the list when available. Tap the magnifying glass to search. Within each section, name matches appear before description and author matches. Community descriptions load from GitHub in the background while this tab is open. Tap a community result to preview it, then choose **Import profile** to save an editable copy under **Your profiles**. You can also download a JSON file from GitHub and use **Import JSON**. [Community profiles on GitHub](../community-profiles/)

Tap **Community ↗** to open the catalog folder on GitHub. To share a profile from the app, tap **Submit** in the profile header. On the first submission, the app guides you through creating and confirming your GitHub fork. Then add an optional author name, copy the JSON, and open GitHub from the dialog. If the filename already exists in the catalog, the app opens that file’s editor so you can replace its contents. Follow **Commit changes… → Propose changes → Create pull request**. [First-time setup and contribution steps](../community-profiles/#share-from-the-app)

### Button mappings

The DSU face-button fields are positional. The label style changes the text displayed on the phone. Each button’s logical field can be edited independently.

| Position | Default Nintendo label | Xbox label | DSU packet field | PlayStation position |
| --- | --- | --- | --- | --- |
| East | A | B | A, byte 37 bit 5, pressure byte 50 | Circle |
| South | B | A | B, byte 37 bit 6, pressure byte 49 | Cross |
| North | X | Y | X, byte 37 bit 4, pressure byte 51 | Triangle |
| West | Y | X | Y, byte 37 bit 7, pressure byte 48 | Square |

**+** uses Options, **−** uses Share, **Home** uses the system-button byte, and **Capture** uses the touch-click byte. The emulator determines how these inputs map to its emulated controller. Touch buttons use full pressure by default. The per-button touch-pressure option uses the value reported by Android. Physical pressure resolution varies by device.

### Combined joystick mode

In **Combined racing**, the touchscreen stick maps horizontal movement to **Left X** and vertical movement to **Right Y**. Up applies proportional throttle and down applies proportional brake with the corresponding emulator bindings. Diagonal movement applies steering and throttle or brake together without generating digital button events.

Set **Combined sticks** in the editor, choose the shared X and Y targets, and mark each participating joystick **Use combined mapping**. The starting preset has one stick. To add a second stick that accelerates when pulled down, enable **Invert vertical** on it. The most recently meaningfully moved group member owns both outputs. Small movements leave the current owner in place. Releasing it falls back to a stick that is still held, or centers the axes when all sticks are released. If several sources write to the same logical axis, the strongest absolute value wins.

### Layout editing

Open **Edit layout** from Play or Profiles. Drag controls directly on the full-size canvas. To resize or change a mapping, tap the control and open **Settings → Control**. Its settings include radius, label, opacity, color and visibility. Joystick settings also include inversion, deadzone, gain, response curve, travel range, fixed or floating origin, and circular or square normalization.

Switch between **Edit** and **Test** on the same canvas to try unsaved changes at gameplay size. The preview on the Play screen is also interactive and scales the gameplay proportions to fit its panel. Both previews show local input. Gameplay uses the saved layout.

To show a short action name near a button, select it in **Edit layout** and open **Settings → Control → Button subtext**. For example, keep **A** inside the button and enter **Slash** as subtext. Droidoller tries below, above, right, then left while staying clear of nearby controls and labels. Leave it blank to omit it. In a crowded layout, make space around the button if the subtext has nowhere to fit.

### First-play control guide

Select any control and enter optional text in **Settings → Control → What this control does**. For example, leave the visible label as **L** and write “Trail a shell behind the kart for defense.” Guides highlight one annotated control at a time on the actual layout. The guide appears above the controller, and the controls remain active.

Profiles with descriptions open the guide the first time you play them. Choose **Done** or **Skip** to dismiss it. Open **Guide** in the gameplay header to see it again. You can turn off **Show control guide on first play** under the editor’s **Settings → Layout**. Descriptions are included in profile exports, and an imported profile starts with its own guide history.

### Stick pickup

A fixed stick accepts a touch just outside its ring and responds from its drawn center as soon as your thumb lands. Enable **Floating origin** in the selected stick’s settings to start from a neutral position wherever your thumb lands nearby. The floating area extends up to 2.5 stick radii. Direct touches on adjacent buttons and the D-pad still work. Once your thumb grabs a stick, it keeps it until lift, even if it travels across another control. **Movement range** adjusts how far you move your thumb to reach full input.

### Layout tools

In **Settings → Layout**, **Snap to grid** aligns centers on a square grid. Set **Spacing** to 8, 12, 16, 24 or 32 dp. A guide and, with touch haptics enabled, a tick indicate each new grid position. Pinch a selected control to resize it directly on the canvas. Use **Mirror** to move the layout to the other hand. Add buttons, sticks or D-pads, and duplicate them for alternate touch positions. Where controls overlap, the last drawn visible control owns a direct touch. The editor can show and select hidden controls. Use **Save** to apply changes to gameplay. Import and export use versioned JSON through Android’s file picker. Imports are limited to 256 KiB and 48 controls. Droidoller creates a new profile ID on import.

### Button gestures

Open the layout editor and choose **Settings → Layout → Button gestures**. **Hold and swipe** is the default for built-in profiles. With **Hold and swipe**, hold a regular button such as **A**, then slide onto **B** or **R** without lifting your thumb. A stays held and the second button follows your thumb. With **Roll between face buttons**, slide from A to B to switch which button is held. Place the face buttons close together to get a brief overlap. A wider gap releases both buttons until your thumb reaches the next one. Shoulders, macros and tap-to-hold buttons use a direct press in Roll mode. **Direct press** keeps the initial control held until lift. In every mode, lifting your thumb leaves inputs from other fingers active.

Choose **+ Thumb rest** under **Settings → Layout** and place it near your buttons. Resting your thumb sends no input. Without lifting, slide onto a regular button to press it, then slide back to the rest or lift to release it. The thumb rest supports swiping with any **Button gestures** setting. Use **Test** to try its position before saving.

### Mouse aim and keyboard buttons

In **Edit layout → Settings → Layout → Mouse aim**, set **Aim area** to **Left half** or **Right half**. Drag in the outlined open space to send relative mouse movement. Lift and reposition your thumb to start another stroke. A drag stays with the mouse until you lift, even if you cross the outline. Start on a button or stick to use it normally. A second finger can hold a button while you aim. The profile saves sensitivity and vertical inversion.

For fire, alternate fire, or other host shortcuts, select a button and go to **Settings → Control → Button actions → Output**. Choose **Mouse click** or **Keyboard** and pick the click or key. A button holds its output until you release it. Keep **Gamepad** for buttons you want the host to see as controller input. With **Test**, you can check the layout and button highlights before saving.

Mouse and keyboard output uses Bluetooth HID. Droidoller lists the mouse first in the composite descriptor so macOS can route relative X/Y to the pointer. Switching into or out of profiles with mouse or keyboard input can reconnect Bluetooth. After upgrading from an earlier mouse-aim build, forget the pairing on both devices and pair again if the cursor stays still. This lets the host read the updated descriptor. Wi-Fi DSU carries gamepad and motion input.

Try pointer movement on the host desktop first. Within a game, bind mouse movement and any clicks or keys in that game's input settings. Some games accept mouse and gamepad together. For games that accept only keyboard and mouse, you can add buttons for **W**, **A**, **S**, and **D** or the movement keys the game expects. A Switch emulator needs to route host mouse input to the game for native mouse aim to work. [NX2Apple keyboard player mapping](https://github.com/LNPANDY/NX2Apple/blob/main/frontend/Sources/NXCore/KeyboardPlayerMode.swift)

### Tap to hold

Select a touchscreen button in **Edit layout**, then open **Settings → Control → Button actions** and turn on **Tap to hold**. For example, map it to **L** to trail an item in Mario Kart while both thumbs handle other controls. Tap it again to release. Its highlight marks that button’s latch. A regular button mapped to the same output can still light up while the latch holds it.

You can add a regular **L** elsewhere on the layout. Pressing that duplicate ends the hold and sends a fresh **L** press after a brief release, so the game can detect both events. Use a direct touch or an assigned volume key to activate a tap-to-hold button. Held outputs clear when the app loses focus or gameplay ends.

### Game rumble

Game rumble and touch haptics are on by default. New installs use **50%** touch intensity and **100%** game rumble. Under **Settings → Controller**, use the separate touch and game rumble controls to tune them. **Bluetooth rumble** or **DSU rumble** appears according to the connection selected on Play. Use **Test vibration** to check the phone motor. The Wi-Fi bridge supports the optional DSU motor extension. Direct DSU game rumble from Astris remains unverified. If a DSU client checked motor support before you enabled rumble, reconnect it.

In **Settings → Controller → Game rumble → Rumble playback**, **Immersive** is the default. It preserves brief peaks, combines both Bluetooth motors and frequency bands, and uses the same vibration envelope for DSU’s scalar motor signal. **Direct** uses the strongest incoming motor level and the earlier Droidoller envelope. Older settings adopt **Immersive** on upgrade. Choose **Direct** to keep the earlier behavior.

Compare **Nonzero rumble reports** under **Diagnostics → Bluetooth HID** before and after reproducing a missing effect. Use the corresponding DSU counter for the Wi-Fi bridge. When the count stays flat, no active motor command reached Droidoller during that interval. **Last nonzero level** shows the strongest band in the latest positive input on a 0–255 scale. Both playback modes require the host to send the effect.

### Volume buttons and touch haptics

In **Edit layout**, select a button and open **Settings → Control → Button actions → Volume key**. Assign Volume up, Volume down, or both in that profile. The button shows the assignment under its label. If a key is shared, its button settings show how many other controls it activates. An unassigned key adjusts system volume.

Droidoller keeps brief taps visible for 35 ms and separates rapid presses of the same logical button with a 17 ms release. Independent sources that hold a button keep it active until they release it. For touch feedback, higher **Haptic intensity** increases pulse duration and, on supported phones, amplitude.

The four face positions have distinct pulses. Shoulders feel like a firmer bumper, triggers build in strength, and the D-pad uses a short step. Compare them under **Settings → Controller → Test touch haptics**. To choose a different signature or silence one control, select the button or D-pad in **Edit layout**, then open **Settings → Control → Haptic feel**. Use **Test** on the editor canvas to try the result. Phones without amplitude control use pulse timing to distinguish the patterns.

### Stick feedback

The center flash is on by default. Open **Settings → Controller → Haptics and appearance → Stick feedback** to enable stick haptics and choose individual cues. You can choose a soft click, mechanical click or firm bump and tune its intensity separately from button haptics.

- **Floating pickup** taps when a floating stick captures your thumb.
- **Return to center** clicks once after moving clearly away and coming back into the deadzone.
- **Full analog output** bumps at the edge of the mapped range, then re-arms after you back off.
- **Straight steering in combined mode** ticks when the active stick centers its horizontal axis while you keep applying throttle or brake.
- **Visual center flash** briefly lights the stick’s center and also works with vibration disabled.

Touch haptics must be on for the motor cues. During active game rumble, the phone motor gives priority to the game. The visual center flash still works.

### Gameplay header and input timing

Tap the profile name to switch profiles without leaving gameplay. **Edit** opens the current layout and returns to gameplay when you save or back out. **Guide** is available when the profile has descriptions.

Enable **Show touch-to-send timing** in **Settings → Network** for an optional header readout. It refreshes once per second. The measurement runs from the Android touch timestamp to the UDP socket accepting the first packet or Android accepting a Bluetooth HID input report. This measures time on the phone. Network transit, emulator processing and display latency are outside the measurement. A dash means there’s no recent successful sample.

### Button macros

Open **Edit layout**, tap a touchscreen button, and go to **Settings → Control**. Turn on **Button macro** in **Button actions**. Its DSU mapping becomes the first output. For **R → A** with Nintendo labels, set **First output** to **R** and **Final output** to **A**, then save the profile.

![The profile editor with R as the first macro output and A as the final output](button-macro.png)

A quick tap plays the entire sequence, including a short tap of the final button. A held touch plays the earlier taps and keeps the final output held until you lift your finger. You can add up to seven follow-up outputs and set the tap length for the sequence. Consecutive steps are separated by a 40 ms release so repeated inputs can register separately. Pressing the same on-screen control again while its sequence is running restarts that sequence. Other touchscreen controls keep their own contributions if they map to the same logical button.

Macros save with the profile and are included in its JSON export. Leaving gameplay or cancelling input clears pending sequences and releases held outputs.

### Motion and tilt calibration

Open **Edit layout → Settings → Motion** and tap the information icon beside **Motion mode** to compare the options. Save the profile after changing modes.

| Mode | What the host receives |
| --- | --- |
| Disabled | Buttons and sticks with motion turned off. |
| Native motion | Gyroscope and accelerometer data. Use this for games with gyro aiming. Wi-Fi hosts need DSU motion support. Bluetooth hosts need to enable motion in the full Switch-style report. |
| Tilt steering | Phone tilt mapped to one stick axis over Bluetooth or Wi-Fi DSU. |
| Native and tilt | Native motion and tilt-to-stick together. |

For tilt steering, hold the phone reasonably upright. Choose **Start calibration**, hold your comfortable neutral position, then choose **Save neutral**. The game toolbar also offers **Calibrate tilt** when tilt is enabled. **Reset neutral** restores the default upright reference. Calibration is saved on this phone for the selected profile. Adjust the tilt axis, angular range, gain, deadzone, smoothing and inversion in the editor.

For native gyro aiming, raise **Gyro sensitivity** if it takes too much phone movement to turn the camera. It ranges from 0.25× to 6× and defaults to 1×. **Gyro smoothing** is off by default. A small amount can steady fine movement at the cost of a slight delay. Set the phone on a stable surface and tap **Calibrate gyro** to measure drift. Keep it still until the app confirms calibration. **Reset gyro calibration** clears the saved correction. Sensitivity and smoothing travel with exported profiles, while calibration stays on the phone.

Droidoller remaps sensors for the current landscape orientation. DSU motion uses acceleration in g and angular velocity in degrees per second. A flat, face-up phone reports DSU acceleration around `(0, -1, 0)`. Bluetooth sends three IMU samples per full report at 15 ms intervals when the host enables the IMU. Reports use Switch Pro Controller axes and factory calibration units. If the gyro feed stops, Droidoller briefly sends zero rotation with the last acceleration so the host can stop moving the camera.

Direct Bluetooth gyro support depends on the host recognizing and enabling the full reports. If slow aim is still too muted, check the game's own gyro deadzone, smoothing and sensitivity. These settings can change how a game responds to the same incoming motion. [Linux gyro replay results](verification.md#linux-gyro-replay)
