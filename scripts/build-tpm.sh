#!/bin/sh
# Статическая сборка libtpms + swtpm (musl). Запускается из build-static.sh.
# Ошибка здесь не ломает сборку QEMU: просто не будет TPM.
set -eu
apk add --no-cache autoconf automake libtool gawk openssl-dev openssl-libs-static \
  libtasn1-dev json-glib-dev net-tools socat
for p in libtasn1-static json-glib-static; do
  apk add --no-cache "$p" 2>/dev/null || echo "пропускаю $p (нет такого пакета)"
done

cd /tmp
curl -fsSL https://github.com/stefanberger/libtpms/archive/refs/tags/v0.10.0.tar.gz | tar xz
cd libtpms-0.10.0
./autogen.sh --prefix=/opt/tpm --with-openssl --with-tpm2 --disable-shared --enable-static
make -j"$(nproc)"
make install

cd /tmp
curl -fsSL https://github.com/stefanberger/swtpm/archive/refs/tags/v0.10.0.tar.gz | tar xz
cd swtpm-0.10.0
export PKG_CONFIG_PATH="/opt/tpm/lib/pkgconfig:${PKG_CONFIG_PATH:-}"
./autogen.sh --prefix=/opt/tpm --with-openssl --without-gnutls \
  --without-cuse --without-seccomp --disable-tests --disable-shared --enable-static
# -all-static (а не -static) говорит libtool собрать полностью статический исполняемый файл;
# -k: продолжать, даже если упадут второстепенные утилиты (swtpm_setup и т.п.)
make -k -j"$(nproc)" LDFLAGS="-all-static" || true

SW=src/swtpm/swtpm
[ -f "$SW" ] && head -c4 "$SW" | grep -q ELF || { echo '!!! swtpm не собрался'; exit 1; }
if readelf -l "$SW" | grep -q INTERP; then echo '!!! swtpm получился динамическим'; exit 1; fi
mkdir -p /opt/tpm/bin
cp "$SW" /opt/tpm/bin/swtpm
