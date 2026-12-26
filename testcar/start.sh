# In the container: the unit's files, storage that really is read-only until
# remounted, no SD card, and sshd.
set -eu
[ -f /hostkey ] || { cp /t/hostkey /hostkey; chmod 600 /hostkey; }
cp /bin/mount /simtools/mount.real
mkdir -p /mnt/app /mnt/system
/simtools/mount.real -t tmpfs tmpfs /mnt/app
/simtools/mount.real -t tmpfs tmpfs /mnt/system
sh /unitsim/make_unit.sh "$TRAIN" 800x298
# mount -uw / -ur as on the unit. Slower than the simulator's, so that the
# test can cut the connection mid-install. Only the two partitions exist.
cat > /bin/mount <<'M'
#!/bin/sh
sleep 0.3
case "$2" in /mnt/app|/mnt/system) ;; *) echo "mount: $2: not a mount point" >&2; exit 1 ;; esac
case "$1" in -uw) o=rw ;; -ur) o=ro ;; *) exit 1 ;; esac
exec /simtools/mount.real -n -o remount,$o "$2"
M
/bin/mount -ur /mnt/app; /bin/mount -ur /mnt/system
mkdir -p /root/.ssh; cp /t/key.pub /root/.ssh/authorized_keys; chmod 700 /root/.ssh; chmod 644 /root/.ssh/authorized_keys
chmod go-w /root
cat > /etc/ssh/sshd_config <<'C'
HostKey /hostkey
PermitRootLogin yes
PasswordAuthentication no
UsePAM no
C
LD_LIBRARY_PATH=/opt/ssh exec /opt/ssh/sshd -D -e
