#!/bin/sh
# Adds the public keys in AddSSHKey/keys/*.pub on the card to the car's list
# of allowed SSH keys. Keys already in the list stay; nothing is removed.
#
#   add_key.sh <card path>
#
# Run on the multimedia processor by final/finalScript.sh. The result goes to
# AddSSHKey/result.txt on the card and ends in one of:
#   ADDSSHKEY_OK       every key on the card is in the car's list
#   ADDSSHKEY_PARTLY   some were refused, the others are in the list
#   ADDSSHKEY_FAILED   the lines above say why; the old list is unchanged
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
SSHD=$APP/eso/hmi/engdefs/scripts/ssh/usr/sbin/sshd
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

{
    echo "Add SSH key"
    grep "Current train" /net/rcc/dev/shmem/version.txt 2>/dev/null
    add_keys
    RC=$?
    rm -f "$PKG/keys.tmp"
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
