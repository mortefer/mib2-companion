#!/bin/sh
# Tests the core module against the stand-in car with a real build:
#   testcar/run.sh [build.zip]
# Needs docker, MIB Cluster Map's repo beside this one as clusterMapPrj, and
# the unit files beside it in unit_sim_units/ (private; not in any repo).
set -eu
HERE=$(cd "$(dirname "$0")" && pwd); AUDI=$(cd "$HERE/../.." && pwd); PRJ=$AUDI/clusterMapPrj
ZIP=${1:-$(ls "$PRJ"/dist/mib-cluster-map_*.zip | tail -1)}; TRAIN=MHI2_ER_AU57x_K3663_1
T=$(mktemp -d "${TMPDIR:-/tmp}/testcar.XXXXXX"); trap 'docker rm -f testcar >/dev/null 2>&1; rm -rf "$T"' EXIT
ssh-keygen -q -t rsa -b 2048 -m PEM -N '' -f "$T/key"; ssh-keygen -q -t rsa -b 2048 -m PEM -N '' -f "$T/hostkey"
python3 - "$T" <<'P'
import struct, sys, zlib, random
def png(path, w, h, seed):  # noise, so that a cut file shows
    r = random.Random(seed); raw = b"".join(b"\0" + r.randbytes(w * 3) for _ in range(h))
    c = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d))
    open(path, "wb").write(b"\x89PNG\r\n\x1a\n" + c(b"IHDR", struct.pack(">IIBBBBB", w, h, 8, 2, 0, 0, 0)) + c(b"IDAT", zlib.compress(raw)) + c(b"IEND", b""))
for n, s in (("window16", 1), ("window33", 2), ("window3", 3)): png(f"{sys.argv[1]}/{n}.png", 160, 96, s)
png(f"{sys.argv[1]}/cluster.png", 1440, 542, 4)
P
mkdir "$T/card"; unzip -q "$ZIP" -d "$T/card"
docker build -q --platform linux/amd64 -t testcar:1 "$HERE" >/dev/null
docker rm -f testcar >/dev/null 2>&1 || :
docker run -d --name testcar --platform linux/amd64 --cap-add SYS_ADMIN --security-opt apparmor=unconfined -p 127.0.0.1:2222:22 -e TRAIN=$TRAIN -v "$T":/t:ro -v "$T/card":/card:ro \
    -v "$AUDI/unit_sim_units/$TRAIN":/unit:ro -v "$PRJ/tests/unit_sim":/unitsim:ro -v "$HERE/start.sh":/start.sh:ro \
    testcar:1 sh /start.sh >/dev/null
i=0; until (sleep 1 | nc 127.0.0.1 2222) 2>/dev/null | grep -q '^SSH-'; do i=$((i+1)); [ $i -lt 40 ] && docker ps -q -f name=testcar | grep -q . || { docker logs testcar; exit 1; }; done
cd "$HERE/.." && CAR_PORT=2222 CAR_KEY="$T/key" CAR_ZIP="$ZIP" CAR_DIR="$T" CAR_RESKIN="$(ls "$AUDI"/mmi-reskin/out/*.zip 2>/dev/null | tail -1)" gradle --console=plain :core:test --rerun ${TESTS:+--tests "$TESTS"}
