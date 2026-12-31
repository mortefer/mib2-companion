#!/bin/sh
# Adds the public keys in AddSSHKey/keys/*.pub on the card to the car's list
# of allowed SSH keys. Keys already in the list stay; nothing is removed.
# Then it looks whether the Toolbox's SSH starts, and mends what it can.
#
#   add_key.sh <card path>
#
# Run on the multimedia processor by final/finalScript.sh. The result goes to
# AddSSHKey/result.txt on the card and ends in one of:
#   ADDSSHKEY_OK       every key on the card is in the car's list
#   ADDSSHKEY_PARTLY   some were refused, the others are in the list
#   ADDSSHKEY_FAILED   the lines above say why; the old list is unchanged
# Above that, one line about SSH itself:
#   SSH_OK        it starts
#   SSH_REPAIRED  it did not start, and does now
#   SSH_UNSURE    its settings are fine, but it did not greet in this test
#   SSH_BROKEN    it does not start; the lines above say why
#   SSH_MISSING   the Toolbox's SSH is not in the car
PATH=/proc/boot:/bin:/usr/bin:/usr/sbin:/sbin:/mnt/app/armle/bin:/mnt/app/armle/sbin:/mnt/app/armle/usr/bin:/mnt/app/armle/usr/sbin:$PATH
export PATH

CARD=$1
PKG=$CARD/AddSSHKey
RESULT=$PKG/result.txt
APP=/mnt/app
ROOT_HOME=/root
SSH_DIR=$ROOT_HOME/.ssh
LIST=$SSH_DIR/authorized_keys
NEW=$LIST.addsshkey-new
SSH=$APP/eso/hmi/engdefs/scripts/ssh
SSHD=$SSH/usr/sbin/sshd
START=$SSH/usr/sbin/start_sshd
KEYGEN=$SSH/usr/bin/ssh-keygen
HOST_KEY=$SSH/etc/ssh_host_rsa_key
TRY=$PKG/ssh_try.txt
APP_WRITABLE=0

# First of all: switch autorun off, or the update starts again at the restart.
if [ -f "$CARD/Swdlautorun.txt" ]; then
    mv -f "$CARD/Swdlautorun.txt" "$CARD/_Swdlautorun.txt" ||
        echo "WARNING: could not rename Swdlautorun.txt: take the card out before the restart"
fi

fail() {
    echo "$1"
    echo "The car's list of keys was not changed."
    return 1
}

# Key lines of the .pub files. The car's sshd is OpenSSH 5.2, which knows
# ssh-rsa but not ed25519 or ecdsa. A whole key's base64 is a multiple of
# four long, so one cut short in copying is refused. "+ <line>" is a usable
# key, "- <text>" is a refused one. CR, from Windows, is dropped, and so are
# backslashes in the comment, which the unit's echo would expand.
read_keys() {
    awk '
        { sub(/\r$/, "") }
        /^[ \t]*$/ || /^#/ { next }
        $1 != "ssh-rsa" { print "- not an RSA public key"; next }
        $2 !~ /^AAAAB3NzaC1yc2E[A-Za-z0-9+\/]+=*$/ || length($2) % 4 || length($2) < 200 {
            print "- damaged or incomplete key"; next }
        { gsub(/\\/, ""); $1 = $1; print "+ " $0 }
    ' "$1"
}

add_keys() {
    FOUND=0
    ADDED=0
    REFUSED=0

    if [ ! -f "$SSHD" ]; then
        echo "NOTE: the MIB2 Toolbox's SSH is not in this car. Unless SSH was installed another way, install it"
        echo "  with the Toolbox (Install SSHD service). That replaces the list of keys, so run this again after it."
    fi
    if ! mount -uw "$APP"; then
        fail "Could not make $APP writable."
        return 1
    fi
    APP_WRITABLE=1

    if [ ! -d "$SSH_DIR" ]; then
        # SSH was installed for passwords only. sshd ignores keys when others
        # can write to the folders above them.
        if ! mkdir "$SSH_DIR"; then
            fail "Could not create $SSH_DIR."
            return 1
        fi
        chmod 700 "$SSH_DIR"
        chmod go-w "$ROOT_HOME/."
    fi

    # Everything is prepared in a new file; the old list is replaced only at
    # the end. awk also ends a last line that has no newline.
    if [ -f "$LIST" ]; then
        N=1
        while [ -e "$PKG/keys_before.$N.txt" ]; do N=`expr $N + 1`; done
        if ! cp "$LIST" "$PKG/keys_before.$N.txt"; then
            fail "Could not save a copy of the old list to the card."
            return 1
        fi
        echo "Old list saved to the card: AddSSHKey/keys_before.$N.txt"
        awk '{ print }' "$LIST" > "$NEW"
        OK=$?
    else
        echo "The car had no list of keys yet."
        : > "$NEW"
        OK=$?
    fi
    if [ $OK -ne 0 ]; then
        fail "Could not write in $SSH_DIR."
        return 1
    fi
    BEFORE=`awk 'END { print NR }' "$NEW"`

    for F in "$PKG"/keys/*.pub; do
        [ -f "$F" ] || continue
        NAME=${F##*/}
        read_keys "$F" > "$PKG/keys.tmp"
        if [ ! -s "$PKG/keys.tmp" ]; then
            echo "$NAME: no key in this file"
            REFUSED=`expr $REFUSED + 1`
        fi
        while read -r SIGN KEY; do
            if [ "$SIGN" != "+" ]; then
                echo "$NAME: $KEY"
                REFUSED=`expr $REFUSED + 1`
                continue
            fi
            FOUND=`expr $FOUND + 1`
            BODY=${KEY#ssh-rsa }
            BODY=${BODY%% *}
            if awk -v b="$BODY" '!/^#/ && index($0, b) { f = 1 } END { exit !f }' "$NEW"; then
                echo "$NAME: already in the car"
            elif echo "$KEY" >> "$NEW"; then
                echo "$NAME: added"
                ADDED=`expr $ADDED + 1`
            else
                fail "Could not write in $SSH_DIR."
                return 1
            fi
        done < "$PKG/keys.tmp"
    done

    if [ $FOUND -eq 0 ]; then
        fail "No usable key on the card. Put the phone's .pub file in AddSSHKey/keys."
        return 1
    fi
    if [ $ADDED -gt 0 ]; then
        # The new list must be the old lines plus the added ones.
        AFTER=`awk 'END { print NR }' "$NEW"`
        if [ "$AFTER" != "`expr $BEFORE + $ADDED`" ]; then
            fail "The new list came out wrong ($BEFORE + $ADDED lines, got $AFTER)."
            return 1
        fi
        chmod 644 "$NEW"
        sync
        if ! mv -f "$NEW" "$LIST"; then
            fail "Could not replace $LIST."
            return 1
        fi
    fi
    echo "Keys added: $ADDED. Lines in the car's list now: `awk 'END { print NR }' "$LIST"`."
    if [ $REFUSED -gt 0 ]; then
        echo "Refused: $REFUSED (see above)."
        return 2
    fi
    return 0
}

# The libraries as the Toolbox's start_sshd names them.
with_libs() {
    LD_LIBRARY_PATH=/net/mmx/mnt/app/root/lib-target:/net/mmx/eso/lib:/net/mmx/mnt/app/usr/lib:/net/mmx/mnt/app/armle/lib:/net/mmx/mnt/app/armle/lib/dll:/net/mmx/mnt/app/armle/usr/lib:$SSH/usr/lib "$@"
}

# sshd's own test of its settings and the car's keys. It says what is wrong.
settings_fine() {
    with_libs "$SSHD" -t -f "$SSH/etc/sshd_config" < /dev/null > "$TRY" 2>&1
    CODE=$?
    sed 's/^/  sshd -t: /' "$TRY"
    echo "  sshd -t returned $CODE"
    return $CODE
}

# Starts SSH the way inetd does, but with nobody at the other end: a working
# one still greets. Never waits longer than 5 seconds.
greets() {
    "$START" < /dev/null > "$TRY" 2>&1 &
    PID=$!
    N=0
    while [ $N -lt 5 ] && kill -0 $PID 2>/dev/null; do sleep 1; N=`expr $N + 1`; done
    kill $PID 2>/dev/null
    sed 's/^/  start_sshd: /' "$TRY"
    if grep "SSH-2" "$TRY" > /dev/null; then return 0; fi
    echo "  start_sshd did not greet"
    return 1
}

key_fine() { with_libs "$KEYGEN" -y -P '' -f "$1" < /dev/null > /dev/null 2>&1; }

mend() {
    for F in "$START" "$SSHD" "$KEYGEN"; do
        if [ ! -x "$F" ]; then echo "  made to run: $F"; chmod 755 "$F"; fi
    done
    # A script with Windows line ends does not start, and nothing says so.
    if awk '/\r$/ { f = 1 } END { exit !f }' "$START"; then
        awk '{ sub(/\r$/, ""); print }' "$START" > "$TRY" && cat "$TRY" > "$START" && echo "  Windows line ends taken out of start_sshd"
    fi
    # Without a key of its own sshd ends at once. ssh-keygen and sshd refuse one that others may read.
    if [ -f "$HOST_KEY" ]; then chmod 600 "$HOST_KEY"; fi
    if ! key_fine "$HOST_KEY"; then
        echo "  the car's own key is missing or damaged; making a new one"
        rm -f "$HOST_KEY.new" "$HOST_KEY.new.pub"
        with_libs "$KEYGEN" -q -t rsa -b 1024 -N '' -f "$HOST_KEY.new" < /dev/null 2>&1 | sed 's/^/  ssh-keygen: /'
        if key_fine "$HOST_KEY.new"; then
            if [ -f "$HOST_KEY" ]; then mv -f "$HOST_KEY" "$HOST_KEY.broken"; fi
            mv -f "$HOST_KEY.new" "$HOST_KEY" && echo "  new key made"
            mv -f "$HOST_KEY.new.pub" "$HOST_KEY.pub"
        else
            echo "  could not make a key"
            rm -f "$HOST_KEY.new" "$HOST_KEY.new.pub"
        fi
    fi
    sync
}

check_ssh() {
    echo
    echo "SSH in the car:"
    if [ ! -d "$SSH" ]; then echo SSH_MISSING; return; fi
    ls -l "$SSH/usr/sbin" "$SSH/usr/bin" "$SSH/usr/lib" "$SSH/etc" 2>&1
    ls -ld "$ROOT_HOME" "$ROOT_HOME/." "$SSH_DIR" "$LIST" 2>&1
    echo "Room:"
    df -k "$APP" 2>&1
    echo "Lines for SSH in inetd.conf:"
    grep ssh /mnt/system/etc/inetd.conf 2>&1 || echo "  none: port 22 stays closed"
    echo "Lines for port 22 in the firewall:"
    grep "port 22 " /mnt/system/etc/pf*.conf 2>&1 || echo "  none: the Wi-Fi does not let SSH through"
    LACKS=0
    for F in "$START" "$SSHD" "$KEYGEN" "$SSH/etc/sshd_config" "$SSH/usr/lib/libcrypto.so.2"; do
        if [ ! -s "$F" ]; then echo "MISSING OR EMPTY: $F"; LACKS=1; fi
    done
    echo "Does it start?"
    settings_fine
    if greets; then echo SSH_OK; return; fi
    if [ $LACKS -eq 1 ]; then
        echo "Install SSH again with the Toolbox (Install SSHD service)."
        echo SSH_BROKEN
        return
    fi
    if [ $APP_WRITABLE -eq 0 ]; then
        if ! mount -uw "$APP"; then echo "Could not make $APP writable."; echo SSH_BROKEN; return; fi
        APP_WRITABLE=1
    fi
    echo "Mending:"
    mend
    echo "Does it start now?"
    settings_fine
    FINE=$?
    if greets; then echo SSH_REPAIRED
    elif [ $FINE -eq 0 ]; then echo SSH_UNSURE
    else
        echo "Install SSH again with the Toolbox (Install SSHD service)."
        echo SSH_BROKEN
    fi
}

{
    echo "Add SSH key"
    grep "Current train" /net/rcc/dev/shmem/version.txt 2>/dev/null
    add_keys
    RC=$?
    check_ssh
    rm -f "$PKG/keys.tmp" "$TRY"
    if [ $APP_WRITABLE -eq 1 ]; then
        rm -f "$NEW"
        sync
        mount -ur "$APP" || echo "WARNING: could not make $APP read-only again; it is after the restart."
    fi
    case $RC in
        0) echo ADDSSHKEY_OK ;;
        2) echo ADDSSHKEY_PARTLY ;;
        *) echo ADDSSHKEY_FAILED ;;
    esac
} > "$RESULT" 2>&1
sync
