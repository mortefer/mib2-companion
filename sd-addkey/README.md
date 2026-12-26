# Add SSH key: SD card package

Adds a phone's or computer's public key to the car's list of allowed SSH keys
(`/root/.ssh/authorized_keys`). Keys already there stay. Needs SSH in the car
first (MIB2 Toolbox, Install SSHD service). RSA keys only: the car runs
OpenSSH 5.2.

## Use

1. `python3 build.py phone.pub` makes `out/add-ssh-key.zip`. Without a key it
   makes the template the phone app adds its own key to.
2. Unpack it at the top of an empty card. Never onto a ClusterMap or Toolbox
   card: it would replace that card's `metainfo2.txt`.
3. Put the card in. If the update does not start by itself in two minutes:
   hold MENU > Software updates > Update > SD.
4. At the end press Cancel at the error-code question; the unit restarts.
5. `AddSSHKey/result.txt` on the card ends in `ADDSSHKEY_OK`, `_PARTLY` or
   `_FAILED`, with the reason above it.

The old list is saved to the card as `AddSSHKey/keys_before.N.txt`. To undo,
delete the key's line from the car's list over SSH.
To use the card again, rename `_Swdlautorun.txt` to `Swdlautorun.txt`.

The Toolbox's own SSH install replaces the whole list: run this after it.

## What it leaves in the car

The key's line, and `engdefs/AddSSHKey.txt`, a 71-byte note. The update format
we copy always installs one file, so there has to be one.

## Tested

In a car: an A6 C7.5 (K3663), package built with `build.py`; the key was added
and the older one kept. A package written by the app has not been in a car yet.
`./test.sh` runs it in MIB Cluster Map's stand-in for the unit.

## Licence

GPL-3.0: `finalScript.sh` and `build.py` follow MIB Cluster Map's.
`thirdparty/metainfo2_signed_header.bin` is from the MIB2 Toolbox (MIT).
