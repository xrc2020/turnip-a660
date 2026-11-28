# Turnip for Adreno 660

Builds the open-source Mesa **Turnip** Vulkan driver for the **Adreno 660**
(Lenovo Legion Phone Duel 2, Snapdragon 888) and packages it as an
AdrenoTools `.zip`.

- Uses the newest **stable** Mesa release (no drafts, no dev builds).
- Built for Android 11 (API 30), KGSL kernel interface.

## Getting the driver

Open the **Releases** page of this repository and download the newest `.zip`.
In the game's GPU driver settings, add that zip and select it.

## Building again

Go to **Actions → Build Turnip for Adreno 660 → Run workflow**.
Leave the box empty for the newest stable Mesa, or type a tag such as
`mesa-26.2.0` to build a specific version.

---

# FPS Overlay app

A floating pill that shows **FPS** and **CPU / GPU / battery temperature**
over any game. Drag it to move it, tap it to switch color. Colors, background,
size, opacity and what it shows can be changed in the app.

Download the newest `FPS-Overlay-r*.apk` from **Releases**.
The FPS counter needs a one-time ADB permission (the app shows the command).
