# How it works

- `core/`: everything but the screens, plain Kotlin. `ClusterMap.kt` is what
  happens in the car, `Car.kt` the SSH connection, `Keys.kt` the phone's key.
- `app/`: the screens, and `Finder.kt`, which finds the car (the Wi-Fi's
  gateway, else the devices on the phone's own hotspot).
- `testcar/`: a stand-in car (clusterMapPrj's unit simulator behind an old
  OpenSSH). `testcar/run.sh` runs the core tests against it.
- `sd-addkey/`: the SD card package that adds a phone's key; the app builds on it.
- `ScreensTest` draws every screen to `app/build/screens/`.

Build: `./gradlew :app:assembleRelease`, then
`app/build/outputs/apk/release/app-release.apk`, signed with the permanent key,
which is kept outside the repo (`../signing-key/`). Always hand out this one,
never a debug build: another signature forces a reinstall, which loses the
phone's key.

## Installing with it

State 2026-12-26, first tries in a real car (an A6 C7.5, K3663, build
v1.2.24-86): finding the car, the app's key by way of Termius and the copying
work. v0.3 then stopped at 99 %: it ended with `rmdir`, which units lack.
v0.4 does without it and installed (`CLUSTERMAP_INSTALL_OK`); everything worked
after the restart. With v0.6 the card made by the app started by itself, added the
key (`ADDSSHKEY_OK`) and the app then connected; Status and Get logs work too (a complete zip of 30 files).
Not confirmed yet: Uninstall. The stand-in
car now lacks the same commands as a real unit (`testcar/Dockerfile`). Links to
`/tmp` and moving a folder on `/mnt/app` (qnx6) work in the car.

1. SSH in the car: MIB2 Toolbox, then green menu > mqbcoding > customization >
   advanced > Install SSHD service.
2. Let the phone in, once per phone and again after the app was removed (each
   install of the app makes its own key; a Termius key on the same phone does
   not count). Either the SD package the app writes (separate, empty card), or
   **From another device**: run the copied command in an SSH session that
   already works. It answers `KEY_ADDED`.
3. Pick the build zip while there is internet; the app keeps a copy.
4. Join the car's Wi-Fi, **Find car**, **Install** / **Update**, ignition on.
5. Hold the power button for 10 seconds.

The car needs no SD card for this. A zip made with the owner's own
`gal_dualscreen.conf` in it installs those settings.

What can go wrong, and what the unit is left with:

| When | What happens |
|---|---|
| Wi-Fi drops while copying | Nothing was installed; the half copy is removed, or replaced next time |
| Wi-Fi drops while the installer runs | It finishes by itself; the app reconnects and shows the result |
| The installer refuses | Its text is under **Details** |
| The map misbehaves afterwards | **Uninstall** in the app, or an SD card with ClusterMap: green menu > Uninstall. The original file is kept on `/mnt/system` too |

To look by hand over SSH: `/mnt/app/mib2companion/ClusterMap` (the build),
`/tmp/clustermap_app_install.txt` (the installer's output, ends with
`APP_RUN_DONE <code>`, gone after a restart),
`/mnt/app/eso/lib/gal_dualscreen/package_version.txt` (what is installed).

## Why it works the way it does

- The build is kept in the car, in `/mnt/app/mib2companion/ClusterMap` (about
  4 MB); uninstall removes it. The unit's `/tmp` cannot hold folders.
- The installer makes `/mnt/app` read-only part way and still writes to `logs/`
  and `backups/` beside itself, so there both are links to `/tmp`, where its own
  card-free mode puts them. `testcar/` has storage that really is read-only.
- Settings: a zip whose `gal_dualscreen.conf` was edited brings its own. Else a
  new build takes over the owner's lines (the installer does), and the same
  build again uses the last install's file.
- The green menu's ClusterMap entries still run from an SD card: it has to be in
  the slot to use them.
- The car is known by its SSH greeting (`OpenSSH_5.2 QNX_Secure_Shell`), read
  before anything is sent. Home routers have SSH too: one was taken for the car.
- `SSH in the car` in the app links to the MIB2 Toolbox and its SSH-Login page.
- The installer runs on its own in the car, as `sh -c '...' &`. With
  `( ... ) &` the unit's shell keeps the connection open until the end.
- The car's sshd is OpenSSH 5.2: RSA keys and SHA-1 algorithms only.
