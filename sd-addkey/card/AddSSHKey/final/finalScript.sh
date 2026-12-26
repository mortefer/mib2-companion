#!/bin/ksh
# Final script of the "Add SSH key" software update. The unit runs it once.
# After MIB Cluster Map's swdl/finalScript.sh (GPL-3.0).
#
# It runs on the RCC processor, which has very few programs: only ksh
# builtins, touch and "on" are used here. The work is done on the multimedia
# processor (MMX) by final/add_key.sh.

echo FinalScript for HW ${1} on medium ${2}...

VOLUME="${2}"
if [ -z "$VOLUME" ] || [ ! -d "$VOLUME/AddSSHKey" ]; then
    if [ -d /net/mmx/fs/sda0/AddSSHKey ]; then
        VOLUME=/net/mmx/fs/sda0
    elif [ -d /net/mmx/fs/sdb0/AddSSHKey ]; then
        VOLUME=/net/mmx/fs/sdb0
    else
        echo AddSSHKey folder not found on an SD card.
        touch /tmp/SWDLScript.Result
        exit 0
    fi
fi
# The same card as the multimedia processor sees it: /net/<node>/fs/sda0
# becomes /fs/sda0.
case "$VOLUME" in
    /net/*/*) LOCAL=/${VOLUME#/net/*/} ;;
    *) LOCAL=$VOLUME ;;
esac

on -f mmx /bin/mount -uw $VOLUME
TRACE=$VOLUME/AddSSHKey/final_trace.txt
echo "==== run: HW=${1} medium=${2} card=$VOLUME mmx-path=$LOCAL" >> $TRACE 2>&1
on -f mmx /bin/sh $LOCAL/AddSSHKey/final/add_key.sh $LOCAL >> $TRACE 2>&1
echo "add_key.sh returned $?" >> $TRACE 2>&1
on -f mmx /bin/mount -ur $VOLUME

echo Done.
touch /tmp/SWDLScript.Result
