# A stand-in car for the core module's tests: MIB Cluster Map's unit simulator
# (the unit's shell version, without the commands units lack) behind
# OpenSSH 5.5, the nearest to the unit's 5.2 that still installs.
FROM debian/eol:squeeze AS ssh
RUN apt-get -qq update && apt-get -qq install -y --force-yes openssh-server >/dev/null
# Greets as the unit's sshd does (same length, in the binary).
RUN LC_ALL=C sed -i 's/OpenSSH_5\.5p1 Debian-6+squeeze8/OpenSSH_5.2 QNX_Secure_Shell-20/' /usr/sbin/sshd && grep -q QNX_Secure /usr/sbin/sshd
RUN mkdir -p /pack && cp /usr/sbin/sshd /pack/ && ldd /usr/sbin/sshd | awk '/=> \// { print $3 }' | xargs -I{} cp {} /pack/
FROM mib-unit-sim:3
COPY --from=ssh /pack /opt/ssh
RUN mkdir -p /var/run/sshd /etc/ssh && (id sshd >/dev/null 2>&1 || echo 'sshd:x:104:65534::/var/run/sshd:/bin/false' >> /etc/passwd) \
 && sed -i 's|^root:\(.*\):[^:]*$|root:\1:/bin/ksh|' /etc/passwd
# What a real unit lacks (tool_probe.txt of an A3 8V P5089). A missing rmdir
# stopped the first install in a real car; this stand-in still had it.
RUN rm -f /bin/egrep /bin/fgrep /bin/rmdir /bin/date /usr/bin/xargs /usr/bin/od /usr/bin/strings /usr/bin/cksum /usr/bin/which /usr/bin/id
