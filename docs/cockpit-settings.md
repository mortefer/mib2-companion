# Cockpit settings: spec

Approved 2026-12-27 and built in 0.8.0, with one change asked for the same
day: nothing is a fixed list, the app reads the menu of the build in the car.
The switches work in a real car (an A6 C7.5, 0.8.0-test3, 2026-12-27).
**Place and size** was only tried against the stand-in car.

## Goal

Switch and place what ClusterMap draws on the cockpit map from the phone: no
SD card, no green menu, no MMI knob.

## What the owner sees

**Home** gets one new button, "Cockpit settings". It is not there until the app
is connected to the car and the menu of the installed ClusterMap can be read
there; when only the second is missing, a line in its place says what to do.

**Cockpit settings** shows the green menu of the ClusterMap in the car: its
screens as a list, then the entries of one. A feature that a later build adds to
its green menu is in the app too, without a new app. See "The menu" below.

- After a tap the app shows what the entry's script said, such as when it counts.
  When a feature's part is not in the car's interface yet, it adds what to do.
- The switches show what the car really has, read back after every change.
- Entries that install again ask first.
- When a change counts only after a restart, **Restart the car's unit** appears
  at the top of the page and on Home, until the unit has restarted. The app tells
  it from what the script says ("Hold the power button ... to reboot", the words
  of `menu_switch.sh`), not from a list. When the part is not in the car yet, a
  restart alone does not help, so it says to install again instead.

**Place and size**, for one tile:

```
+------------------------------------+
|  (gauge)     cockpit      (gauge)  |   preview, true to scale
|         [tile]                     |
+------------------------------------+
 Left / right           135 px
 [-]  ||||||||||||||||||||||||  [+]
 Up / down              113 px
 [-]  ||||||||||||||||||||||||  [+]
 Size                   142 px
 [-]  ||||||||||||||||||||||||  [+]

 [Left gauge] [Right gauge] [Built-in place]

 [            Save            ]
 [           Cancel           ]
```

- **The wheels replace the MMI knob.** Swipe one and it turns: one pixel for
  each click, with a short vibration. A fast swipe moves three pixels for each
  click. The - and + buttons move exactly one pixel.
- **The preview** shows the window, the tile and the other tiles that are on.
  Dragging the tile there is for the rough move only: one pixel on the phone is
  about two on the cockpit.
- On the A6/A7 C7.5 the preview also shows both gauges, the traffic sign, the
  turn card and the street name. On other cars it is an empty window: their
  layouts are not measured.
- "Left gauge" and "Right gauge" are for the round car data on the C7.5 only.
- The cockpit follows while a wheel turns, within about half a second.
- A tile with no values yet (standing still, no route) shows samples meanwhile.
- **Save** keeps the place for the next start and the next install. **Cancel**
  and Back put the tile back where it was.

## What it needs

- The same ClusterMap build in the car and on this phone, however it was
  installed. The first time after an install from a card the app brings the
  build's files to the car (about 4 MB, nothing is installed). After an install
  from this app they are there already, and stay usable when another build is
  chosen on the phone. Else a line names the version to choose, in place of the button.
- The phone on the car's Wi-Fi. To see the changes live, the map has to be on
  the cockpit too, so the phone is connected **with a cable**. A wireless
  adapter needs the same Wi-Fi.
- To place a tile, the map must have been on the cockpit once since the car
  started: the player then says how big the window is. The switches work
  without that.

## How it works

- **Switching:** the build's own green-menu scripts (`GEM/car_data_on.sh` and
  so on) from `/mnt/app/mib2companion/ClusterMap`. They already know what else
  has to change with a setting and put it back. They run on their own, like the
  installer, so a lost connection cannot stop one half way.
- **Moving:** the app writes the tile's `/tmp/clustermap-*.place`, which the
  player reads four times a second. Only the newest place is sent, so a fast
  swipe does not queue up.
- **Saving:** `scripts/menu_switch.sh`, once for each of the four gaps and the
  size.
- **Samples:** the tile's `.move` file, with a word that the car's knob code
  ignores, so the MMI knob keeps its normal job.

## The menu

`Menu.kt` reads `GEM/cluster-map.esd`, the scripts in `GEM/`, `speed_place.sh`
and `menu_switch.sh`, all from the car. It knows no feature by name:

| In the build | In the app |
|---|---|
| Entries whose scripts write the same setting, one with OFF in its text | a switch; more than one ON entry: also a choice under it |
| The same without OFF | a choice |
| An entry that writes several settings which have their own switches ("all on") | a button |
| Entries that run `speed_place.sh` | one **Place and size** row for that tile |
| "Turn the knob" for a number (`x.sh knob`, with `KEY=` in `x.sh`) | a wheel over the values `menu_switch.sh` takes, and **Set** |
| Anything else, such as a status | a button that shows what the script says |

A setting that is not in the car's file shows what counts then. The app takes that
from the scripts (`` `setting KEY VALUE` `` in a status script, `*) v=N` in a knob
script), and a tile's type and place from what the player last drew. When neither
says it, the app says "Not set yet".

Left out: install, uninstall, restart, status and logs (the app has its own), collecting
files for porting (needs the card), and switching to turn-by-turn.

So for a new feature in ClusterMap to show up well: write settings through
`menu_switch.sh KEY VALUE WHEN` in plain sight, say ON and OFF in the texts, name
the default in the status script (`` `setting KEY VALUE` ``), and place tiles with
`speed_place.sh`. The picture on the cockpit setting has no
state in the app for that reason: `full_frame.sh` writes it itself.

## When something goes wrong

- **Wi-Fi lost while placing:** nothing was saved. The car stops showing
  samples by itself after 20 to 40 seconds. The tile stays where it was last
  moved until the car restarts, then returns to the saved place.
- **Wi-Fi lost while switching or saving:** the car finishes the change by
  itself. The app reads the real state at the next connection.
- **The car refuses a change:** the switch goes back and the car's own message
  is shown.
- The car's storage is read-only again after every change.

## Not in the first version

- A box to type commands: too easy to break a car with it.
- Car data's bar source: it is only in the settings file, not in the green menu.
- Settings while not connected.

## Checked before it goes to anyone

1. The stand-in car, with a real build: every switch, both styles, moving,
   Save, Cancel, a lost connection, and a build from an SD card.
2. Pictures of both screens, with small and large text.
3. In the A6 with a cable: each wheel, Save, a restart, and the place is kept.
