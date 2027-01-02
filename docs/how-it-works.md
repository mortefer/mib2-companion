# How it works

- `core/`: everything but the screens, plain Kotlin. `ClusterMap.kt` is what
  happens in the car, `Car.kt` the SSH connection, `Keys.kt` the phone's key.
  `Menu.kt` and `Cockpit.kt` are the cockpit settings (`docs/cockpit-settings.md`).
- `app/`: the screens, and `Finder.kt`, which finds the car (the gateway
  of each Wi-Fi, else the devices on the phone's own hotspot, else those on the Wi-Fi).
  `Releases.kt` downloads ClusterMap's releases from GitHub.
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
Install and
Uninstall also worked in an RS3 (its owner's screenshots). The stand-in
car now lacks the same commands as a real unit (`testcar/Dockerfile`). Links to
`/tmp` and moving a folder on `/mnt/app` (qnx6) work in the car.

1. SSH in the car: from 0.8.5 by the app's own SD package, when it is missing.
   Or MIB2 Toolbox 4.1, then green menu > mqbcoding > customization >
   advanced > Install SSHD service.
2. Let the phone in, once per phone and again after the app was removed (each
   install of the app makes its own key; a Termius key on the same phone does
   not count). Either the SD package the app writes (separate, empty card), or
   **From another device**: run the copied command in an SSH session that
   already works. It answers `KEY_ADDED`.
3. Pick the build zip while there is internet; the app keeps a copy.
4. **Connect to the car's Wi-Fi** (or join it in the phone's settings and tap
   **Find car**), then **Install** / **Update**, ignition on.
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

## TSR Eastern Europe

`Tsr.kt` takes a zip of the `TSRCountry` folder after `tsr.py` prepared it (with
`package.conf` and `files/`), puts it in `/mnt/app/mib2companion-tsr/TSRCountry` and runs the
project's own `install.sh`, `uninstall.sh` and `status.sh` there; they do the
checks, the backup and the way back. The app relies on those three names, on
`TSRCOUNTRY_INSTALL_OK` / `TSRCOUNTRY_UNINSTALL_OK`, on `FROM` and `COUNTRY` in
`package.conf`, and on the backup `*.tsr-original` beside the library, which says that it is
installed. The paths in its green menu page are changed to that folder, so the page
works without a card, except for copying the library. **Not tried in a car yet.**

## Restart

`ClusterMap.restart()` does what Audi's own engineering script in the K3663's
firmware does (`/eso/hmi/engdefs/scripts/performePersReset.sh`; the MIB2 Toolbox uses the same):
put `/etc/ooc.allow.reset` there (for that `/mnt/system` is writable for a
moment), write `hmi-sys-reset` to `/dev/ooc/reset`, take the file away again. The
unit's own service then saves, shuts down and starts again. Audi's memory
watchdog uses the same entry. Not while an install or uninstall runs, nor while
M.I.B. flashes. A change that waits for a restart leaves
`/tmp/mib2companion.restart` in the car: `/tmp` is RAM, so the restart takes it
away, whoever did it. Without that entry, or when the car still answers 20
seconds later, the app says to hold the power button instead. **Works in an A6
C7.5** (K3663, 0.8.0-test7, 2026-12-28); not tried in another car yet.

**Not `mib2_ioc_flash reboot`** (M.I.B., ClusterMap's `GEM/reboot.sh`, this app up
to 0.8.0-test5): it was made for updates, when that service is not running. It
tells the power chip that the main processor has shut down while the service
still runs. In an A6 (K3663, 2026-12-28) the unit went off and did not start
again by itself. The tool can also write that chip's program. There is no
`shutdown` program in the firmware.

By hand: MENU, the knob pressed and the upper right soft key together restart an
A6 C7.5 at once. No program on the main processor handles these keys, so the app
cannot ask for the same.

## Screenshots

`Screens.kt`, with the factory's `/eso/bin/apps/dmdt`; it needs neither an SD
card nor ClusterMap in the car. The picture is in the unit's `/tmp` until it is fetched.

- `dmdt ts 0 file.png` takes the centre screen. For the cluster it does nothing
  (K3663, 2026-12-26). So the app reads which window the cluster shows (`gs`),
  puts that one on the centre screen (`dc 99 <window>`, `sc 0 99`), takes the
  picture and goes back (`sb 0`; if that did nothing, `sc 0 <context before>`).
- Window 33 is the car's own map, 3 the phone's. 3 exists only while Android
  Auto or CarPlay runs; wireless Android Auto cannot run while the phone is on
  the car's Wi-Fi, hence the cable.
- The switch, the picture and the way back are one command that a lost
  connection does not stop. Each dmdt call has a time limit.
- **Android Auto on the centre screen cannot be taken** (K3663, two tries,
  2026-12-26: only the cursor). It is two windows, 16 (the car's menus) over 59,
  and `gd` lists 59 as a `stream` with 0 buffers: the decoder puts it on the
  screen by itself, and the display service only has a hole there (read from its
  code; other windows below do not help). The app sees that in `gd` and says
  so; Android Auto's notification on the phone has a screenshot link, with its
  developer settings on. The car's
  own screens can be taken (works, 0.7).
- The same goes for the cluster where ClusterMap's window 3 is such a stream, as
  in every log of an RS3 with a phone's map on (P5089). So up to 0.7.7 that
  car only ever gave a picture of its own map. On the K3663 it is a `window`
  and works. **Now ClusterMap hands the picture over** (its `player/shot.h`): the
  app makes `/tmp/clustermap-shot.ask`, the player asks the phone for a whole
  picture (a keyframe) and writes the next one to `.h264`, then `.ready` with its
  size and the part that the cluster shows. The phone decodes it (`Video.kt`).
  Nothing restarts and no screen changes. If the phone does not answer, one
  comes anyway about once a minute (60 s in the RS3's logs), so it can take that
  long. An older ClusterMap is told apart by the request staying there. A Pixel decodes a
  1080p sample right (2026-12-27); **the whole way was not tried in a car yet.**
- A map bigger than the centre screen (RS3, P5089: 1440x455 in a 1440x542
  cluster, `gd` and `gs`) lost its right 640 pixels that way, and the car's small
  route window lay on top of it (0.7.7, tester, 2026-12-27). There the app first asks
  for the cluster itself (`ts 4`, then `ts 1`). **That works in the RS3**
  (0.7.8-test1, the tester's picture, 2026-12-27), but the map in it is moved 476
  pixels to the left: its first third is missing and as much is black on the
  right. So the app also takes the map's window on the centre screen, which holds
  the left 800 pixels, finds by how much the two overlap (`join` in `Picture.kt`)
  and joins them. If they do not fit, as when the car moves, it shows the left
  part and says so. The joining worked with the tester's two pictures; the whole
  way was not tried in an RS3 yet.
- A picture of the car's own map can simply be right: in the tester's second round
  ClusterMap was no longer installed (`gal` without its hook in the log). The app
  now says that.
- Tried in the car (K3663, 2026-12-26, 0.7): the cluster map comes out right,
  800x298 at the top of an 800x480 picture; the app cuts the rest off.

## Why it works the way it does

- The build is kept in the car, in `/mnt/app/mib2companion/ClusterMap` (about
  4 MB); uninstall removes it. The unit's `/tmp` cannot hold folders.
- The installer makes `/mnt/app` read-only part way and still writes to `logs/`
  and `backups/` beside itself, so there both are links to `/tmp`, where its own
  card-free mode puts them. `testcar/` has storage that really is read-only.
- Every file is written with `chmod 755`, the rights files on an SD card have in
  the car. `enable_hook.sh` installs `stream-player` only when it is runnable and
  says nothing otherwise: up to v0.7.4 the car kept its old player (found in
  the A6, 2026-12-26, when a new build's functions did nothing). `CarTest`
  compares the installed player with the build's.
- Settings: a zip whose `gal_dualscreen.conf` was edited brings its own. Else a
  new build takes over the owner's lines (the installer does), and the same
  build again uses the last install's file.
- The green menu's ClusterMap entries in the car still run from an SD card: it has
  to be in the slot to use them. **Cockpit settings** in the app runs the same
  scripts from the copy in the car, with no card.
- The car is known by its SSH greeting (`OpenSSH_5.2 QNX_Secure_Shell`), read
  before anything is sent. Home routers have SSH too: one was taken for the car.
- The app ties its connection to the Wi-Fi itself (`Finder.kt`), so the Wi-Fi need
  not be Android's main network. With Android's "stay connected without
  internet?" left unanswered, mobile data stays the main one and the app still
  reaches the car (Pixel, 2026-12-26); after "Yes" the phone has no internet.
- **Connect to the car's Wi-Fi** (`CarWifi.kt`, Android 10+) asks Android for that
  one Wi-Fi, for this app only (`WifiNetworkSpecifier`); no permission the owner
  has to grant. The name comes from Android's own list (`WifiPick.kt`, the
  companion device picker), because an own scan needs the location permission;
  Location must be on. Without a list the name is typed. Apps cannot read saved
  passwords, so it is typed once.
- That Wi-Fi is remembered only once the car was found on it. The first version
  kept what was typed, joined the Wi-Fi at home for good and looked only there.
- While the app is open it looks for the car every 5 seconds (`MainModel.glance`),
  by its greeting, with a login only when the car is back. Android does not
  rejoin a Wi-Fi without internet, so the app asks again for one it joined
  itself, as long as it is open. Tested with an imitated Wi-Fi only.
- Android ends such a request with the same `onUnavailable` for everything
  (`WifiNetworkFactory.java`): the owner's no, a Wi-Fi not seen in about four
  scans (some 40 seconds), a connection that failed four times, the phone's Wi-Fi
  being off, the app being in the background. Up to 0.8.0 the app took all of them
  for the owner's no and gave up, and a tap or its own 20-second limit threw away
  the request that was under way, with its scans. From 0.8.1 there is one request
  at a time, a tap joins it, and only an end with Android's window open counts as
  a no. The network is let go as soon as it is lost, so that coming back starts
  from nothing, as after a restart of the app.
- Android takes the network, and a Wi-Fi joined this way, from an app that is left.
  From 0.8.8 a foreground service (`TaskService.kt`, type `connectedDevice`) is there
  while a task runs (`State.runs`), with a notification that shows its progress; it
  also keeps the processor awake. `MainModel.follow` starts and ends it with the
  task, and tells the end in a second notification when the app is not on screen.
  When Android closes the screen meanwhile, the model stays and the next
  `MainActivity` takes it over, so that two never work in the car at once.
  GitHub downloads and the SD card are without it. Worked in the A6 (test build 0.8.7,
  2027-01-02): left 8 seconds into a copy, which ran on to its end.
- A file that cannot be written is tried three times, with `/mnt/app` made writable
  again each time (`Car.write`, from 0.8.8): other software in the car makes it
  read-only after saving something of its own. An install failed half way through its
  copy, most likely by that (A6, 2027-01-02); nothing was changed then.
- **The app's log** (`History.kt`; "Connection history" up to 0.8.2) keeps the last
  events in `files/connection.txt` (100 KB): no Wi-Fi name, password or key. From
  0.8.2 also the app's version, the Wi-Fi networks and what each address answered,
  when it changes. From 0.8.4 also, after a search that found no car, a closer
  look (`Finder.inspect`: three tries at port 22 with times, the other ports); the
  SSH library's steps when a connection fails; crashes; and in `files/tasks.txt`
  (300 KB) every task with its steps and what the car said. `MainModel.report` puts
  it together for sharing and takes the Wi-Fi's name and password out once more.
- Port 22 that opens and closes without a word (issue 4, a Superb with P4526): the
  original firmware has no SSH line in `inetd.conf`, and its firewall blocks the
  port, so the Toolbox's install did run; what does not start is `sshd` itself.
  It says why only to the unit's own log. It ends silently without a host key of
  its own, and the Toolbox does not replace a damaged one. From 0.8.4 the app says
  "SSH in the car does not start", stays on that Wi-Fi (10.173.189.x is the units'
  own), and the SD package checks and mends SSH (`check_ssh` in `add_key.sh`).
  In that car (2026-12-31, 0.8.4) the check worked: none of the SSH programs were
  there. The Toolbox card lacked `Toolbox/apps/sshd`, and its script opens the port
  and says "Done" all the same.
- From 0.8.5 the SD package installs SSH itself. `SshFiles.kt` gets the programs
  from a fixed commit of the Toolbox's repository, each checked by SHA-256, and
  keeps them; they are not in this repo or the APK (QNX's builds). The script uses
  the Toolbox's folder, `inetd.conf` line and backup names (`*.bu`, made before the
  first change), or its uninstall would bring back our version as the original. The
  port is opened last, once SSH starts, for the car's own Wi-Fi (`wlan_if`), the
  cable (`dbg_if`) and a Wi-Fi the car is a guest on (`pf.mlan0.conf`), not for the
  mobile network as the Toolbox does. Tried in the stand-in unit with the Superb's
  original firewall files and stand-ins for the SSH programs (2027-01-02): new, as in
  issue 4, failed copies, and the Toolbox's install and uninstall after it. Not
  tried in a car yet.
- A car that is a guest on another Wi-Fi is not its gateway. From 0.8.2 **Find car**
  then tries every address there, and remembers the one it found. Not tried with
  a car yet.
- `SSH in the car` in the app links to the MIB2 Toolbox and its SSH-Login page.
- The installer runs on its own in the car, as `sh -c '...' &`. With
  `( ... ) &` the unit's shell keeps the connection open until the end.
- The car's sshd is OpenSSH 5.2: RSA keys and SHA-1 algorithms only.
