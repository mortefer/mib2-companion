#!/bin/sh
# Runs the built package in MIB Cluster Map's stand-in for the head unit
# (image mib-unit-sim:3: the unit's own shell version, without the commands
# units lack). mount and on are fakes, so this does not prove the unit's own
# update process, its autorun, or that /root is on /mnt/app.
set -eu
HERE=$(cd "$(dirname "$0")" && pwd)
T=$(mktemp -d "${TMPDIR:-/tmp}/addkey.XXXXXX"); trap 'rm -rf "$T"' EXIT
for k in mac phone second; do ssh-keygen -q -t rsa -b 2048 -N '' -C "$k key" -f "$T/$k"; done
ssh-keygen -q -t ed25519 -N '' -C new -f "$T/ed"
python3 "$HERE/build.py" >/dev/null
cp -R "$HERE/out/sdcard" "$T/card"
cat > "$T/run.sh" <<'IN'
FAILS=0
ok() { if [ "$2" = "$3" ]; then echo "ok    $1"; else echo "FAIL  $1: want [$2] got [$3]"; FAILS=$((FAILS+1)); fi; }
last() { tail -1 /fs/sda0/AddSSHKey/result.txt; }
lines() { wc -l < /root/.ssh/authorized_keys; }
# An empty card with the given keys in, then the update's final script.
run() {
    rm -rf /fs/sda0; mkdir -p /fs; cp -R /t/card /fs/sda0; : > /tmp/mounts
    for k in ${1+"$@"}; do cp /t/$k /fs/sda0/AddSSHKey/keys/; done
    again
}
again() { /bin/ksh /fs/sda0/AddSSHKey/final/finalScript.sh FM2 /net/mmx.mibhigh.net/fs/sda0 >/dev/null; }
car() { rm -rf /root/.ssh; mkdir /root/.ssh; cp /t/mac.pub /root/.ssh/authorized_keys; }
printf_() { /simtools/printf "$@"; }

mkdir -p /net/mmx.mibhigh.net /net/mmx /mnt/app/eso/hmi/engdefs/scripts/ssh/usr/sbin
ln -s /fs /net/mmx.mibhigh.net/fs; ln -s /fs /net/mmx/fs
: > /mnt/app/eso/hmi/engdefs/scripts/ssh/usr/sbin/sshd
cat > /bin/on <<'E'
#!/bin/sh
shift 2; exec "$@"
E
rm -f /bin/mount
cat > /bin/mount <<'E'
#!/bin/sh
echo "$*" >> /tmp/mounts
[ ! -f /tmp/mount_fails ] || [ "$2" != /mnt/app ]
E
chmod 755 /bin/on /bin/mount

car; run phone.pub
ok "phone added" ADDSSHKEY_OK "`last`"; ok "two lines" 2 "`lines`"
ok "Mac key kept, first" "`cat /t/mac.pub`" "`head -1 /root/.ssh/authorized_keys`"
ok "phone key whole" "`cat /t/phone.pub`" "`tail -1 /root/.ssh/authorized_keys`"
ok "autorun off" yes "`[ ! -f /fs/sda0/Swdlautorun.txt ] && [ -f /fs/sda0/_Swdlautorun.txt ] && echo yes`"
ok "old list on the card" "`cat /t/mac.pub`" "`cat /fs/sda0/AddSSHKey/keys_before.1.txt`"
ok "/mnt/app read-only at the end" "-ur /mnt/app" "`grep /mnt/app /tmp/mounts | tail -1`"
ok "no leftovers" authorized_keys "`ls /root/.ssh`"
ok "result file to the caller" yes "`[ -f /tmp/SWDLScript.Result ] && echo yes`"
cp /root/.ssh/authorized_keys /t/result_keys
again; ok "second run changes nothing" "ADDSSHKEY_OK 2" "`last` `lines`"

car; printf_ '%s' "`cat /t/mac.pub`" > /root/.ssh/authorized_keys; run phone.pub
ok "old list without a last newline" "ADDSSHKEY_OK 2" "`last` `lines`"
car; run phone.pub second.pub; ok "two keys at once" "ADDSSHKEY_OK 3" "`last` `lines`"
car; /simtools/printf '%s\r\n' "`cat /t/phone.pub`" > /t/win.pub; run win.pub
ok "Windows line ends" "`cat /t/phone.pub`" "`tail -1 /root/.ssh/authorized_keys`"
rm -rf /root/.ssh; run phone.pub; ok "no list yet" "ADDSSHKEY_OK 1" "`last` `lines`"
ok "new list's mode" "-rw-r--r--" "`ls -l /root/.ssh/authorized_keys | awk '{ print substr($1, 1, 10) }'`"
car; run; ok "no key on the card" "ADDSSHKEY_FAILED 1" "`last` `lines`"
car; run ed.pub; ok "ed25519 refused" "ADDSSHKEY_FAILED 1" "`last` `lines`"
car; cp /t/phone /t/private.pub; run private.pub; ok "private key refused" "ADDSSHKEY_FAILED 1" "`last` `lines`"
ok "private key not in the result" 0 "`grep -c PRIVATE /fs/sda0/AddSSHKey/result.txt`"
car; head -c 200 /t/phone.pub > /t/cut.pub; run cut.pub; ok "cut key refused" "ADDSSHKEY_FAILED 1" "`last` `lines`"
car; run ed.pub phone.pub; ok "one good, one refused" "ADDSSHKEY_PARTLY 2" "`last` `lines`"
car; : > /tmp/mount_fails; run phone.pub; rm /tmp/mount_fails
ok "/mnt/app stays read-only" "ADDSSHKEY_FAILED 1" "`last` `lines`"
rm /mnt/app/eso/hmi/engdefs/scripts/ssh/usr/sbin/sshd; car; run phone.pub
ok "no Toolbox SSH: noted" "1 ADDSSHKEY_OK" "`grep -c NOTE: /fs/sda0/AddSSHKey/result.txt` `last`"
[ $FAILS = 0 ]
IN
docker run --rm --platform linux/amd64 -v "$T":/t mib-unit-sim:3 sh /t/run.sh
# A real OpenSSH reads the merged list.
[ "$(ssh-keygen -lf "$T/result_keys" | wc -l | tr -d ' ')" = 2 ] && echo "ok    OpenSSH reads both keys"
python3 - "$HERE/out/sdcard" <<'PY'
import hashlib, pathlib, re, sys
card = pathlib.Path(sys.argv[1]); t = (card / "metainfo2.txt").read_bytes().decode("latin1")
s = lambda p: hashlib.sha1((card / p).read_bytes()).hexdigest()
assert re.search(r'FinalScriptChecksum = "(\w+)"', t)[1] == s("AddSSHKey/final/finalScript.sh")
assert s("AddSSHKey/GEM/AddSSHKey.txt") in t and s("AddSSHKey/final/hashes.txt").upper() in t
print("ok    metainfo2.txt checksums")
PY
