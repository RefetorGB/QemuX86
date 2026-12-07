#!/bin/sh
# Статическая сборка libtpms + swtpm (musl). Запускается из build-static.sh.
set -eu
apk add --no-cache autoconf automake libtool gawk openssl-dev openssl-libs-static \
  libtasn1-dev json-glib-dev net-tools
cd /tmp
curl -fsSL https://github.com/stefanberger/libtpms/archive/refs/tags/v0.10.0.tar.gz | tar xz
cd libtpms-0.10.0
./autogen.sh --prefix=/opt/tpm --with-openssl --with-tpm2 --disable-shared --enable-static
make -j"$(nproc)"
make install
cd /tmp
curl -fsSL https://github.com/stefanberger/swtpm/archive/refs/tags/v0.10.0.tar.gz | tar xz
cd swtpm-0.10.0
export PKG_CONFIG_PATH=/opt/tpm/lib/pkgconfig
LDFLAGS="-static" ./autogen.sh --prefix=/opt/tpm --with-openssl --without-gnutls \
  --without-cuse --without-seccomp --disable-tests --disable-shared --enable-static
make -j"$(nproc)"
make install
