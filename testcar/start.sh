# In the container: the unit's files, storage that really is read-only until
# remounted, no SD card, and sshd.
set -eu
[ -f /hostkey ] || { cp /t/hostkey /hostkey; chmod 600 /hostkey; }
cp /bin/mount /simtools/mount.real
mkdir -p /mnt/app /mnt/system
/simtools/mount.real -t tmpfs tmpfs /mnt/app
/simtools/mount.real -t tmpfs tmpfs /mnt/system
sh /unitsim/make_unit.sh "$TRAIN" 800x298
# The display tool as a K3663 behaved on 2026-12-26: "gs" says something only
# on a terminal, "ts" takes the centre screen (0) and silently ignores every
# other number, and writes its file a moment after it returned. The windows
# the two screens show are in /tmp/dm_front and /tmp/dm_cluster, and those that
# are video straight from the decoder in /tmp/dm_video, for the tests to change.
# With /tmp/dm_wide it has the 1440x542 cluster of an RS3 (P5089, 2026-12-27), and
# /tmp/dm_direct is the number that "ts" takes the whole cluster for, if any.
mv /mnt/app/eso/bin/apps/dmdt /mnt/app/eso/bin/apps/dmdt.stub
cat > /mnt/app/eso/bin/apps/dmdt <<'M'
#!/bin/sh
[ "$LD_LIBRARY_PATH" = /eso/lib:/lib:/usr/lib ] || { echo "ldd:FATAL: Could not load library libdmdt_core.so" >&2; exit 1; }
now=`cat /tmp/dm_centre 2>/dev/null || echo 24`; win=`cat /tmp/dm_cluster 2>/dev/null || echo 33`; front=`cat /tmp/dm_front 2>/dev/null || echo 16 41`
echo "$*" >> /tmp/dm_calls
case "$1" in
gs) [ -t 1 ] || [ -n "$LD_PRELOAD" ] || exit 0
    echo "displaymanager reports the following system information:"
    echo "	number of displayables: 6"; echo "	number of displays: 2"
    echo "display 0:"; echo "	name: display0"; echo "	size: 800 x 480"; echo "	context id: $now"
    for w in $front; do echo "		$w (--)"; done
    echo "display 1:"; echo "	name: <error>"; echo "	size: 0 x 0"; echo "	context id: 73"
    for w in $win; do echo "		$w (--)"; done ;;
gd) if [ -f /tmp/dm_wide ]; then echo "	20  	window    	328  x 180 	2   		--"; echo "	33  	window    	1440 x 455 	2   		--"; else /mnt/app/eso/bin/apps/dmdt.stub gd; fi
    for w in `cat /tmp/dm_video 2>/dev/null`; do echo "	$w  	stream    	0    x 0   	0   		--"; done ;;
dc) shift; c=$1; shift; echo "$*" > /tmp/dm_ctx$c ;;
sc) [ "$2" = 0 ] || exit 0; echo $now > /tmp/dm_before; echo $3 > /tmp/dm_centre ;;
sb) [ -f /tmp/dm_stuck ] || cat /tmp/dm_before > /tmp/dm_centre ;;
ts) if [ "$2" != 0 ]; then [ "$2" = "`cat /tmp/dm_direct 2>/dev/null`" ] && cp /t/cluster.png "$3"; exit 0; fi
    if [ $now = 24 ]; then set -- $1 $2 $3 $front; else set -- $1 $2 $3 `cat /tmp/dm_ctx$now`; fi
    p=/t/window$4.png
    (sleep 0.7; head -c 3000 $p > $3; sleep 0.2; cat $p > $3) > /dev/null 2>&1 < /dev/null & ;;
*) exec /mnt/app/eso/bin/apps/dmdt.stub "$@" ;;
esac
exit 0
M
chmod 755 /mnt/app/eso/bin/apps/dmdt
# The unit's shutdown service: a word written to /dev/ooc/reset counts only
# while /etc/ooc.allow.reset is there. It takes the connections with it when
# /tmp/ooc_restarts is there. The tool that must not be used is there too.
mkdir -p /dev/ooc /net/rcc/usr/apps; mkfifo /dev/ooc/reset; : > /net/rcc/usr/apps/mib2_ioc_flash
(set +e; while :; do
    read word < /dev/ooc/reset || continue
    if [ -f /etc/ooc.allow.reset ]; then echo "$word" >> /tmp/ooc_calls; else echo "refused $word" >> /tmp/ooc_calls; continue; fi
    # Every sshd but the first, which only listens.
    [ -f /tmp/ooc_restarts ] && for p in /proc/[0-9]*; do
        [ $p != /proc/1 ] && grep -q sshd $p/cmdline 2>/dev/null && kill -9 ${p#/proc/}
    done
done) &
mv /bin/on /bin/on.stub
cat > /bin/on <<'M'
#!/bin/sh
if [ "$1 $2" = "-f rcc" ]; then echo "$*" >> /tmp/on_calls; exit 0; fi
exec /bin/on.stub "$@"
M
chmod 755 /bin/on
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
