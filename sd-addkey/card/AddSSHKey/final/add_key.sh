#!/bin/sh
# Adds the public keys in AddSSHKey/keys/*.pub on the card to the car's list
# of allowed SSH keys. Keys already in the list stay; nothing is removed.
# Then it looks whether SSH starts, mends what it can, and installs it from
# AddSSHKey/ssh when the app put its files there. Same places, line and backup
# names as the MIB2 Toolbox's sshd_install.sh, so the two can follow each other.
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
#   SSH_INSTALLED it was not there, or not whole, and is now
#   SSH_OTHER     another SSH answers on port 22; left alone
#   SSH_UNSURE    its settings are fine, but it did not greet in this test
#   SSH_BROKEN    it does not start; the lines above say why
#   SSH_MISSING   SSH is not in the car, and not on the card either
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
FROM=$PKG/ssh
ETC=/mnt/system/etc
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
        echo "NOTE: SSH is not in this car yet; see below."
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

# The program behind port 22, from inetd's first active line for it.
served() { awk '$1 == "ssh" { print $6; exit }' $ETC/inetd.conf 2>/dev/null; }

size_of() { ls -l "$1" 2>/dev/null | awk '{ print $5; exit }'; }

# Whether $1 holds every file of the list, whole.
whole() {
    BAD=0
    while read -r NAME SIZE MODE; do
        [ -n "$NAME" ] || continue
        if [ "`size_of "$1/$NAME"`" != "$SIZE" ]; then echo "  not whole: $1/$NAME"; BAD=1; fi
    done < "$FROM/files.txt"
    return $BAD
}

make_app_writable() {
    [ $APP_WRITABLE -eq 1 ] && return 0
    if ! mount -uw "$APP"; then echo "Could not make $APP writable."; return 1; fi
    APP_WRITABLE=1
}

put_back() {
    rm -rf "$SSH"
    if [ -d "$SSH.before" ]; then mv "$SSH.before" "$SSH"; fi
    sync
    echo "  SSH is as it was before."
}

# The whole folder is made anew; the old one stays beside it until SSH starts.
install_ssh() {
    echo "Installing SSH:"
    if ! whole "$FROM"; then echo "  make the card again with the app"; return 1; fi
    ROOM=`df -k "$APP" 2>/dev/null | awk 'NF > 5 { n = $(NF - 2) } END { print n }'`
    case "$ROOM" in
        ''|*[!0-9]*) ;;
        *) if [ "$ROOM" -lt 10000 ]; then echo "  only $ROOM KB free, 10000 needed"; return 1; fi ;;
    esac
    make_app_writable || return 1
    # Left by a run that was cut off: then that one is the old folder.
    if [ -d "$SSH.before" ]; then rm -rf "$SSH"
    elif [ -d "$SSH" ]; then mv "$SSH" "$SSH.before" || { echo "  could not move the old folder"; return 1; }
    fi
    if ! mkdir -p "$SSH/etc" "$SSH/usr/sbin" "$SSH/usr/bin" "$SSH/usr/lib" "$SSH/usr/libexec"; then put_back; return 1; fi
    while read -r NAME SIZE MODE; do
        [ -n "$NAME" ] || continue
        cp "$FROM/$NAME" "$SSH/$NAME" && chmod $MODE "$SSH/$NAME"
    done < "$FROM/files.txt"
    cp "$FROM/etc/sshd_config" "$SSH/etc/sshd_config"
    cp "$SSH/usr/lib/libcrypto.so.2" "$SSH/usr/lib/libcrypto.so"
    chmod 755 "$SSH" "$SSH/etc" "$SSH/usr" "$SSH/usr/sbin" "$SSH/usr/bin" "$SSH/usr/lib" "$SSH/usr/libexec"
    chmod 644 "$SSH/etc/sshd_config"
    if ! whole "$SSH" || [ ! -s "$SSH/etc/sshd_config" ]; then put_back; return 1; fi
    for K in ssh_host_rsa_key ssh_host_dsa_key ssh_host_key; do
        for F in $K $K.pub; do
            if [ -s "$SSH.before/etc/$F" ]; then cp -p "$SSH.before/etc/$F" "$SSH/etc/$F"; fi
        done
    done
    mend
    settings_fine
    FINE=$?
    if greets; then WORD=SSH_INSTALLED
    elif [ $FINE -eq 0 ]; then WORD=SSH_UNSURE
    else put_back; return 1
    fi
    # As the Toolbox leaves them: scp is looked for there.
    cp "$SSH/scp_wrapper" "$ROOT_HOME/scp" && chmod 755 "$ROOT_HOME/scp"
    # sshd ignores the keys when others can write to the folder above them.
    chmod go-w "$ROOT_HOME/."
    rm -rf "$SSH.before"
    sync
    echo "  SSH is in the car; only with a key, not with a password"
}

# Puts $1.new in place of $1. The first original stays as $1.bu, the Toolbox's
# name for it: its uninstall brings that one back.
replace() {
    if [ ! -f "$1.bu" ]; then
        cp -p "$1" "$1.bu"
        if [ "`size_of "$1.bu"`" != "`size_of "$1"`" ]; then echo "  no room to save $1"; rm -f "$1.bu" "$1.new"; return 1; fi
    fi
    mv -f "$1.new" "$1"
}

open_inetd() {
    C=$ETC/inetd.conf
    if [ "`served`" = "$START" ] || [ "`served`" = "/net/mmx$START" ]; then return 0; fi
    cp -p "$C" "$C.new" || return 1
    { awk '$0 !~ /sshd/' "$C"; echo "ssh        stream tcp nowait root /net/mmx$START in.sshd"; } > "$C.new"
    N=`awk '$0 !~ /sshd/' "$C" | awk 'END { print NR + 1 }'`
    if [ "`awk 'END { print NR }' "$C.new"`" != "$N" ] || ! grep "$START in.sshd" "$C.new" > /dev/null; then
        echo "  the new inetd.conf came out wrong"; rm -f "$C.new"; return 1
    fi
    replace "$C" && echo "  inetd.conf: line for SSH added"
}

# Lets SSH through from the car's own Wi-Fi and the engineering cable, and from
# a Wi-Fi the car is a guest on (mlan0). Not from the mobile network.
open_wall() {
    PFCTL=$APP/armle/sbin/pfctl
    for C in $ETC/pf*.conf; do
        [ -f "$C" ] || continue
        if grep "port 22 " "$C" > /dev/null; then continue; fi
        case "$C" in */pf.mlan0.conf) GUEST=1 ;; *) GUEST=0 ;; esac
        cp -p "$C" "$C.new" || return 1
        awk -v guest=$GUEST '
            function let(i) { print "pass in quick on $" i " proto tcp from any to ($" i ") port 22 keep state allow-opts" }
            /^[ \t]*wlan_if[ \t]*=/ { wlan = 1 }
            /^[ \t]*dbg_if[ \t]*=/ { dbg = 1 }
            /^[ \t]*ext_if[ \t]*=/ { ext = 1 }
            { print }
            !done && !/^[ \t]*#/ && / port domain keep / {
                print ""; print "# SSH Access"
                if (wlan) let("wlan_if")
                if (dbg) let("dbg_if")
                if (ext && guest) let("ext_if")
                done = 1
            }' "$C" > "$C.new"
        if ! grep "port 22 " "$C.new" > /dev/null || [ "`size_of "$C.new"`" -le "`size_of "$C"`" ]; then
            echo "  $C: no place found for SSH, left as it is"; rm -f "$C.new"; continue
        fi
        # Every old line must be there, and one empty one: a full disk cuts the end off.
        if [ "`awk '!/port 22 |# SSH Access/ { n++ } END { print n }' "$C.new"`" != "`awk '!/# SSH Access/ { n++ } END { print n + 1 }' "$C"`" ]; then
            echo "  $C: the new one came out wrong, left as it is"; rm -f "$C.new"; continue
        fi
        # Only when the unit's own check takes the old file: then it must take the new one.
        if [ -x "$PFCTL" ] && "$PFCTL" -n -f "$C" > /dev/null 2>&1 && ! "$PFCTL" -n -f "$C.new" > "$TRY" 2>&1; then
            echo "  $C: the firewall refuses the new one, left as it is"; cat "$TRY"; rm -f "$C.new"; continue
        fi
        replace "$C" || return 1
        echo "  $C: port 22 opened"
    done
    grep "port 22 " $ETC/pf*.conf > /dev/null 2>&1
}

# inetd and the firewall, when they have no line for SSH yet. Counts after the restart.
open_port() {
    if [ "`served`" = "$START" ] || [ "`served`" = "/net/mmx$START" ]; then
        if grep "port 22 " $ETC/pf*.conf > /dev/null 2>&1; then return 0; fi
    fi
    echo "Opening port 22:"
    if ! mount -uw /mnt/system; then echo "  could not make /mnt/system writable"; return 1; fi
    open_wall && open_inetd
    DONE=$?
    sync
    mount -ur /mnt/system || echo "WARNING: could not make /mnt/system read-only again; it is after the restart."
    return $DONE
}

# $1: the word for SSH itself.
finish() {
    if open_port; then echo "$1"; else echo "SSH starts, but the car does not let it through."; echo SSH_BROKEN; fi
}

check_ssh() {
    echo
    echo "SSH in the car:"
    ls -l "$SSH/usr/sbin" "$SSH/usr/bin" "$SSH/usr/lib" "$SSH/etc" 2>&1
    ls -ld "$ROOT_HOME" "$ROOT_HOME/." "$SSH_DIR" "$LIST" 2>&1
    echo "Room:"
    df -k "$APP" 2>&1
    echo "Lines for SSH in inetd.conf:"
    grep ssh $ETC/inetd.conf 2>&1 || echo "  none: port 22 stays closed"
    echo "Lines for port 22 in the firewall:"
    grep "port 22 " $ETC/pf*.conf 2>&1 || echo "  none: the Wi-Fi does not let SSH through"
    OTHER=`served`
    if [ -n "$OTHER" ] && [ "$OTHER" != "$START" ] && [ "$OTHER" != "/net/mmx$START" ] && [ -x "$OTHER" ]; then
        echo "Another SSH is behind port 22: $OTHER"
        echo SSH_OTHER
        return
    fi
    LACKS=0
    for F in "$START" "$SSHD" "$KEYGEN" "$SSH/etc/sshd_config" "$SSH/usr/lib/libcrypto.so.2"; do
        if [ ! -s "$F" ]; then echo "MISSING OR EMPTY: $F"; LACKS=1; fi
    done
    if [ -s "$START" ] && [ -s "$SSHD" ]; then
        echo "Does it start?"
        settings_fine
        if greets; then finish SSH_OK; return; fi
        if [ $LACKS -eq 0 ]; then
            make_app_writable || { echo SSH_BROKEN; return; }
            echo "Mending:"
            mend
            echo "Does it start now?"
            settings_fine
            FINE=$?
            if greets; then finish SSH_REPAIRED; return; fi
            if [ $FINE -eq 0 ]; then finish SSH_UNSURE; return; fi
        fi
    fi
    if [ ! -s "$FROM/usr/sbin/sshd" ]; then
        echo "The card has no SSH to install: make it again with the app, with internet. Or use the Toolbox (Install SSHD service)."
        if [ -d "$SSH" ]; then echo SSH_BROKEN; else echo SSH_MISSING; fi
        return
    fi
    if install_ssh; then finish $WORD; else echo SSH_BROKEN; fi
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
