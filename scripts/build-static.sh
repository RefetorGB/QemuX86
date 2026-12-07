#!/bin/sh
# Запускается внутри alpine:3.20 (arm64). Собирает СТАТИЧЕСКИЙ QEMU:
# такой бинарник работает на Android без bionic/NDK.
set -eu
apk add --no-cache build-base git python3 py3-setuptools ninja meson pkgconf \
  flex bison perl curl tar xz bash linux-headers \
  glib-dev pcre2-dev zlib-dev pixman-dev libffi-dev util-linux-dev \
  bzip2 file binutils

# Статические версии библиотек: в части версий Alpine их нет отдельным пакетом
for p in glib-static zlib-static pixman-static util-linux-static pcre2-static \
         libffi-static gettext-static musl-libintl; do
  apk add --no-cache "$p" 2>/dev/null || echo "пропускаю $p (нет такого пакета)"
done

JOBS="$(nproc)"
mkdir -p /opt/deps/lib/pkgconfig
export PKG_CONFIG_PATH=/opt/deps/lib/pkgconfig

has_lib() { find /lib /usr/lib /usr/local/lib /opt/deps/lib -name "$1" 2>/dev/null | grep -q .; }

# --- libslirp: в Alpine НЕТ libslirp.a (только .so), а -static требует .a -> собираем сами ---
build_slirp() {
  cd /tmp
  for v in 4.8.0 4.7.0; do
    rm -rf "libslirp-v$v"
    if curl -fsSL "https://gitlab.freedesktop.org/slirp/libslirp/-/archive/v$v/libslirp-v$v.tar.gz" | tar xz; then
      cd "libslirp-v$v"
      echo "$v" > .tarball-version
      meson setup build --prefix=/opt/deps --libdir=lib --default-library=static --buildtype=release
      ninja -C build install
      cd /tmp
      return 0
    fi
  done
  return 1
}
build_slirp || { echo '!!! не удалось собрать libslirp'; exit 1; }

# --- pixman: запасной вариант, если pixman-static не нашёлся ---
if ! has_lib libpixman-1.a; then
  echo "pixman-static нет в Alpine, собираю pixman из исходников"
  cd /tmp
  curl -fsSL https://cairographics.org/releases/pixman-0.43.4.tar.gz | tar xz
  cd pixman-0.43.4
  meson setup build --prefix=/opt/deps --libdir=lib --default-library=static --buildtype=release \
    -Dtests=disabled -Ddemos=disabled -Dgtk=disabled -Dlibpng=disabled
  ninja -C build install
fi

# Проверка до долгой сборки: без этих .a линковка упадёт в самом конце
for l in libslirp.a libpixman-1.a; do
  has_lib "$l" || { echo "!!! нет $l"; exit 1; }
done
for l in libglib-2.0.a libz.a libpcre2-8.a; do
  has_lib "$l" || echo "предупреждение: не нашёл $l (если линковка упадёт, причина здесь)"
done
pkg-config --static --libs slirp pixman-1 glib-2.0 >/dev/null || { echo '!!! pkg-config не видит slirp/pixman/glib'; exit 1; }

cd /tmp
curl -fsSLO "https://download.qemu.org/qemu-${QEMU_VERSION}.tar.xz"
tar xf "qemu-${QEMU_VERSION}.tar.xz"
cd "qemu-${QEMU_VERSION}"
./configure --static --prefix=/usr/local \
  --target-list=x86_64-softmmu,aarch64-softmmu \
  --enable-slirp --enable-download \
  --disable-docs --disable-werror --disable-gtk --disable-sdl --disable-opengl \
  --disable-guest-agent --disable-curses --disable-libusb --disable-usb-redir \
  --disable-vde --disable-brlapi \
  --disable-bzip2 --disable-zstd --disable-lzo --disable-snappy --disable-lzfse \
  --disable-libssh --disable-curl --disable-nettle --disable-gcrypt --disable-gnutls \
  --disable-libnfs --disable-libiscsi --disable-numa --disable-linux-io-uring \
  --disable-seccomp --disable-cap-ng --disable-attr --disable-selinux \
  --disable-fuse --disable-libudev
make -j"$JOBS"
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

# Все бинарники обязаны быть статическими (на Android нет musl-загрузчика)
for f in $P/bin/*; do
  if readelf -l "$f" | grep -q INTERP; then echo "!!! $f не статический"; exit 1; fi
done
# прошивки для UEFI должны быть на месте
for f in edk2-x86_64-code.fd edk2-i386-vars.fd edk2-aarch64-code.fd edk2-arm-vars.fd; do
  [ -s "$P/share/qemu/$f" ] || { echo "!!! нет $f"; exit 1; }
done
tar -czf /src/dist/qemu-android-arm64.tar.gz -C $P .
ls -lh /src/dist
