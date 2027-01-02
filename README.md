# MIB2 Companion

[![Buy me a coffee](https://img.shields.io/badge/Buy%20me%20a%20coffee-optional-FFDD00?logo=buymeacoffee&logoColor=black)](https://buymeacoffee.com/mortefer)

This app is free. If it helped you, you can buy me a coffee. A donation does not
buy support or a guarantee.

An Android app that installs [MIB Cluster Map](https://github.com/MacsInSpace/mib-cluster-map)
on an Audi/VW MIB2 High unit over the car's own Wi-Fi. No SD card, no laptop.
It also changes ClusterMap's settings from the phone, restarts the unit, shows
the status, fetches the logs, takes screenshots of the car's screens and uninstalls.

**Early version, at your own risk.** It changes files on your car's unit. Use
it on your own car only.

> **This app is for debugging:** trying builds quickly, reading the status and
> fetching logs. The normal way to install MIB Cluster Map is the SD card.
>
> **The green menu (GEM) still needs the SD card.** Its ClusterMap entries run
> from the card, so keep a card with MIB Cluster Map in the slot when you use them.

<p>
  <img src="docs/screenshots/1-find.png" width="19%" alt="Not connected, with the button Connect to the car's Wi-Fi">
  <img src="docs/screenshots/2-copying.png" width="19%" alt="Copying to the car, 17%">
  <img src="docs/screenshots/3-installing.png" width="19%" alt="Installing in the car">
  <img src="docs/screenshots/4-installed.png" width="19%" alt="Installed: hold the power button for 10 seconds">
  <img src="docs/screenshots/5-connected.png" width="19%" alt="Connected: the build is in the car">
</p>

## What you need

- A MIB2 **High** unit that MIB Cluster Map supports.
- SSH in the car. The SD card the app makes installs it when it is missing (from
  app 0.8.5, not tried in a car yet). The [MIB2 Toolbox](https://github.com/jilleb/mib2-toolbox)
  (4.1) works too; the app has its steps under **SSH with the MIB2 Toolbox instead**.
- A phone with Android 8 or later.
- A MIB Cluster Map build: the app downloads a release, or you choose a zip (not unpacked).

## Use

1. Get the APK from [Releases](../../releases/latest) and open it on the phone.
2. **Once per phone:** let the phone into the car. Either with a separate, empty
   SD card that the app prepares, or from a device that already gets in over SSH.
3. While you have internet, tap **On this phone**, then **Download from GitHub**
   (from app 0.8.2) or **Choose a file**.
4. In the car, ignition on: tap **Connect to the car's Wi-Fi**, choose it from
   the list and enter its password. Then **Install** or **Update**.
5. When it says **Installed**, park and tap **Restart the car's unit**, or hold the
   car's power button for 10 seconds.

**Connect to the car's Wi-Fi** (from app 0.7.6, Android 10 or later) connects
only this app, so the rest of the phone should keep its mobile data. The list
is Android's own and needs Location switched on; the app does not get your
location. Once the car was found, one tap is enough. While the app is open, it
keeps trying to connect again, as when you come back to the car or its unit
restarts (better from app 0.8.1, not tried in a car yet). To choose another Wi-Fi:
⋮ > **Car's Wi-Fi**. The app's version is at the end of the ⋮ menu.

**You can leave the app while it works** (from app 0.8.8):
go to another app or lock the phone, and the install goes on. A notification shows
how far it is, and another one says how it ended. Android 13 and later asks once
whether the app may show them; without them the install goes on all the same. Stay
near the car, and do not swipe the app away from the recent apps: that may stop it.

**If something does not work** (from app 0.8.4): tap **Share the app's log** under
the message, or ⋮ > **The app's log** to share, copy, save or read it. It says what
each address answered, why SSH failed and what the car said during an install. It
holds the phone's model and the addresses on the Wi-Fi, but not the Wi-Fi's name
or password, nor the phone's key. In 0.8.2 it is ⋮ > **Connection history**.

**"SSH in the car does not start"** means that the car opens the port for SSH and
hangs up at once. Make the SD card with the app again (⋮ > **Let this phone in**),
with internet: it mends SSH or installs it, and writes how it went to
`AddSSHKey/result.txt` on the card.

**SSH from the app's card and the MIB2 Toolbox** can follow each other: both use
the same places in the car. A car whose SSH works keeps it as it is. New ones let
nobody in with a password, only with a key. Good to know:
- The app gets the SSH files from the Toolbox's GitHub page when it makes the card.
- The Toolbox's **Install SSHD service** brings login with a password back. With an
  `id_rsa.pub` of your own on its card it also replaces the list of keys: then make
  the app's card again.
- The Toolbox's uninstall takes SSH out, also the one from the app's card.

**Or as before:** join the car's Wi-Fi in the phone's settings. The app finds the
car by itself, or tap **Find car**. That Wi-Fi has no internet, so Android may ask
whether to stay connected. Leave that question unanswered. The app then talks to
the car over Wi-Fi, and everything else on the phone keeps using mobile data. If
you answer **Yes**, the phone uses the car's Wi-Fi for everything and is without
internet until you leave it. Tried on a Pixel; other phones may differ.

**TSR Eastern Europe** (from app 0.8.4, not tried in a car yet): the app also installs the
[traffic sign change](https://github.com/mortefer/tsr-eastern-europe). Copy the library
from your car and prepare the card with `tsr.py` as described there, then zip the
card's `TSRCountry` folder and choose it with **On this phone** > **Choose a file**.
Installing, updating, status and uninstalling then need no card. Do not pass that
zip on: it is made for your car only and holds Audi's software.

**Cockpit settings** (from app 0.8) is ClusterMap's green menu on the phone, read
from the car: switch things on and off, and place and size the tiles with
wheels instead of the MMI knob. It needs no SD card.

- The button appears once the app is connected to the car and the **same build**
  is in the car and on the phone (**On this phone**). Otherwise a line says what is missing.
- After an install from an SD card, the app first brings the menu's files to the
  car, once. It installs nothing then.
- To see changes live, connect the phone with a cable.
- The app shows what that build offers. ClusterMap v1.2.24 has no tiles to place
  yet, so there is no **Place and size** with it.

**Restart the car's unit** (from app 0.8) appears when a change needs it. Only use
it while parked. If the screen stays dark for more than two minutes, press MENU,
the knob and the upper right soft key together (tried in an A6 C7.5), or hold
the power button for 10 seconds.

**Screenshot** (from app 0.7) saves a picture in the phone's gallery. It needs no SD card.

- **Centre screen:** the car's own screens. **Android Auto there cannot be taken
  with this app.** The phone can do it, with Android Auto's developer settings
  on: in Android Auto's settings, tap **Version and permission info** about ten
  times. While Android Auto is connected, its notification on the phone then has
  a screenshot link.
- **Cluster map:** the map in the cluster, without the dials. Connect the phone
  with a cable for it: wireless Android Auto needs the Wi-Fi that the app uses
  for the car. In some cars, such as an RS3, it also needs a ClusterMap build that
  hands the picture over; no release has that yet, and it was not tried in a car.

Update the app over the old one. If you remove it first, its key is gone and
you have to let the phone in again.

## Tested in a car

| | A6 C7.5, MHI2_ER_AU57x_K3663 | Audi RS3 (reported by its owner) |
|---|---|---|
| Find the car, connect | works | works |
| Let the phone in from another device | works | |
| Let the phone in with a card made by the app | works, app 0.6: the update started by itself | |
| Install, restart | works, app 0.4 (over an earlier version, see below) | works (over an earlier version, see below) |
| Status, Get logs | work, app 0.6 | |
| Cockpit settings, switches | work, app 0.8 | |
| Cockpit settings, place and size | works, app 0.8 | |
| Restart the car's unit | works, app 0.8 | |
| Screenshot, cluster map | works, app 0.7 (Android Auto by cable) | |
| Screenshot, centre screen | works, app 0.7 (the car's own screens) | |
| Uninstall | not yet, only against a stand-in car | works |

An empty field: not known or not tried. Other cars: not tried yet.

**Installed with app 0.7.4 or older?** Update the app and install your build
once more. Those versions left out the program that draws the map in the
cluster: the car kept the one from an earlier installation, and a car without
one shows no phone map there.

## If something goes wrong

- **Details** shows what the car said. **Uninstall** (⋮ menu) puts the original back.
- An SD card with MIB Cluster Map works as before, for installing and uninstalling.

## Privacy

The app talks to the car, and to GitHub when you tap **Download from GitHub**.
**Find car** looks for SSH on the devices of the Wi-Fi you are on. The phone's key is made on the phone and stays
there; the car gets the public half. The name and password of the car's Wi-Fi
stay on the phone too.

## For developers

[docs/how-it-works.md](docs/how-it-works.md). Build with `./gradlew :app:assembleRelease`
(JDK 17, Android SDK 36, Python 3).

## My other projects

- [TSR Eastern Europe](https://github.com/mortefer/tsr-eastern-europe): makes traffic sign
  recognition work in Eastern European countries where Audi blocks it.
- [Faultline](https://github.com/mortefer/faultline): reads and clears fault codes on VAG cars
  from an Android phone, through a VNCI 6154A.

## Licence

GPL-3.0, see [LICENSE](LICENSE). Others' work in it: [licences.txt](app/src/main/assets/licences.txt),
also in the app under ⋮ > Licences.
