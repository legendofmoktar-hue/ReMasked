# Majora ReMasked

**Tailored for High Res 60 FPS with Player Model Mods in Majora’s Mask 3D.**

Supports Android, Windows, Linux, and macOS.

Majora ReMasked builds on [tgacquin’s DekUI](https://github.com/tgacquin/mm3d-dekui), the [Azahar emulator](https://github.com/azahar-emu/azahar), and [Project Restoration](https://restoration.zora.re/). It runs MM3D through an adapted 3DS emulator; it is not a game recompilation or a native rewrite of the game.

[Downloads](https://github.com/OTPR26/DekUI-Fork/releases) · [Android setup](docs/android/SETUP.md) · [Build instructions](docs/android/BUILD.md)

![Majora ReMasked masks](src/android/app/src/main/res/drawable-nodpi/dekui_launcher_masks.png)

## Features

- Single-screen gear, masks, items, maps, file select, and Bomber’s Notebook inherited from DekUI.
- A full-screen menu for touch, mouse, and controllers.
- Controller bindings and button-layout preferences, touch overlay controls, and screen swapping.
- Remappable R3 Pictograph control, independent of equipped items.
- English, French and Spanish game-language selection before starting gameplay.
- Separate presentation and native game FPS counters.
- Customizable Wii U Style HUD with adjustable positions, scale, spacing, and visibility; custom textures supported including Henriko's 4K Texture Pack.
- Separate Field of View and Camera Distance controls
- Adjustable walk, climb, and swim speeds.
- Optional controller-neutral English item prompts.
- Adult Link appearance mod generated on the device from your own OoT3D ROM, with adult voice clips imported from that ROM.
- Dark Link appearance mod with red eyes, a matching sword, and adult voices.
- Twilight Princess Link generated from your own GameCube Twilight Princess ROM, including action voices, matching high-resolution textures from subfolders, and an optional TP Master Sword and sheath.
- Original green, blue, and red tunic variants, an optional Master Sword model and matching HUD icon, and matching textures from your own OoT3D texture pack when available.

## Omega Edition

The Android Omega Edition adds a memory-aware performance governor, a dark cyan/violet Material
theme, and an in-game tier/FPS/available-RAM badge. The governor samples
`ActivityManager.MemoryInfo.availMem` and selects Strict below 1.5 GiB, Balanced from 1.5–3 GiB,
and Unrestricted above 3 GiB; its resolution scale follows the selected tier (1x/2x/3x). Android
memory-trim callbacks force Strict mode and defer Dynarmic JIT-cache clearing to the emulation
thread. Renderer texture-cache purging remains a TODO because its GL resources are render-thread
owned.
Dynarmic JIT caches created at each tier use 32/64/128 MiB limits.

Omega also records bounded ARM execution transitions to `citra_jit_profile.dat`. Profile writes
run in the background only after an idle window and when sampled process CPU use is below 50%.
Dynarmic currently has no safe API to AOT-compile a guest block without executing it, so predicted
block compilation remains a TODO. Automatic idle-texture compression, shader-level early-Z for
opaque geometry, and FXAA/anisotropic tier toggles are also TODOs; they are not enabled because
the current renderers do not provide safe runtime hooks for them. The in-game **Copy Text** sheet
pauses emulation and provides the UI skeleton, but PixelCopy/OCR integration is not yet available.

## Get started

1. Install the package for your platform from [Releases](https://github.com/OTPR26/DekUI-Fork/releases).
2. Select your own **Majora’s Mask 3D USA Rev 1 / v1.1** ROM during setup.
3. Open Settings to choose a custom-texture folder, controller bindings, and HUD options.
4. For Adult Link or Dark Link, open **Settings → Mods**, select your own supported OoT3D ROM and optional texture folder, then generate the mod before starting gameplay.
5. For Twilight Princess Link, choose that player model in **Settings → Mods**, select your own GameCube Twilight Princess ROM (ISO, GCM, or RVZ) and optional texture folder, then generate the mod. Texture matching searches subfolders.

No game ROM, imported player model, imported voices, save file, or personal texture pack is supplied with the release. Generated assets stay on your device. Changing Adult Link, tunic, sword, or voice selection requires restarting gameplay. See [setup](docs/android/SETUP.md) for details.


## Credits and license

- **tgacquin / DekUI:** single-screen MM3D design, game presentation, and the original fork.
- **Azahar and Citra contributors:** emulator foundations.
- **leoetlino / Project Restoration contributors:** Restoration patches and features.
- Additional libraries and contributors retain their original notices throughout the source tree.

This project retains its upstream GPL licensing; see [license.txt](license.txt) and the notices in individual files and dependencies. Majora ReMasked is an unofficial fan project and is not affiliated with Nintendo. The new Deku flower branding and mask startup artwork are included with this fork; inherited emulator credits remain in place.

For the upstream DekUI feature and development notes, see [the preserved upstream README](docs/UPSTREAM-DEKUI.md).
