#!/bin/sh
# Запускается внутри alpine:3.20 (arm64). Собирает СТАТИЧЕСКИЙ QEMU:
# такой бинарник работает на Android без bionic/NDK.
set -eu
apk add --no-cache build-base git python3 py3-setuptools ninja meson pkgconf \
  flex bison perl curl tar xz bash linux-headers \
  glib-dev glib-static pcre2-dev zlib-dev zlib-static \
  pixman-dev pixman-static libffi-dev util-linux-dev util-linux-static \
  libslirp-dev bzip2
cd /tmp
curl -fsSLO "https://download.qemu.org/qemu-${QEMU_VERSION}.tar.xz"
tar xf "qemu-${QEMU_VERSION}.tar.xz"
cd "qemu-${QEMU_VERSION}"
./configure --static --prefix=/usr/local \
  --target-list=x86_64-softmmu,aarch64-softmmu \
  --enable-slirp --enable-download \
  --disable-docs --disable-werror --disable-gtk --disable-sdl --disable-opengl \
  --disable-guest-agent --disable-curses --disable-libusb --disable-usb-redir \
  --disable-vde --disable-brlapi --disable-bzip2 --disable-zstd --disable-lzo --disable-snappy --disable-lzfse --disable-libssh --disable-curl --disable-nettle --disable-gcrypt --disable-gnutls --disable-libnfs --disable-libiscsi --disable-numa --disable-linux-io-uring --disable-seccomp --disable-cap-ng --disable-attr --disable-selinux --disable-fuse --disable-libudev
make -j"$(nproc)"
make install DESTDIR=/tmp/inst
# swtpm для виртуального TPM 2.0 (необязательно: при ошибке QEMU всё равно соберётся)
sh /src/scripts/build-tpm.sh || echo '!!! swtpm не собрался, TPM будет недоступен'
P=/src/dist/pkg
rm -rf /src/dist; mkdir -p $P/bin $P/share
for b in qemu-system-x86_64 qemu-system-aarch64 qemu-img; do
  cp /tmp/inst/usr/local/bin/$b $P/bin/; strip $P/bin/$b
done
cp -r /tmp/inst/usr/local/share/qemu $P/share/
if [ -x /opt/tpm/bin/swtpm ]; then cp /opt/tpm/bin/swtpm $P/bin/ && strip $P/bin/swtpm; fi
tar -czf /src/dist/qemu-android-arm64.tar.gz -C $P .
ls -lh /src/dist
