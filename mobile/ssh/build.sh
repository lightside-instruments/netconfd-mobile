#!/bin/sh
set -eu
output=$1
export CGO_ENABLED=1
case "$2" in
 android)
  export GOOS=android
  case "$3" in
   arm64-v8a) export GOARCH=arm64; triple=aarch64-linux-android ;;
   armeabi-v7a) export GOARCH=arm GOARM=7; triple=armv7a-linux-androideabi ;;
   x86) export GOARCH=386; triple=i686-linux-android ;;
   x86_64) export GOARCH=amd64; triple=x86_64-linux-android ;;
   *) exit 1 ;;
  esac
  export CC="$(dirname "$4")/${triple}24-clang"
  exec go build -trimpath -buildmode=c-shared -ldflags="-s -w -extldflags=-Wl,-soname,libymssh.so,-z,max-page-size=16384" -o "$output" .
  ;;
 ios)
  export GOOS=ios GOARCH=arm64
  export CC="$(xcrun --sdk iphoneos -f clang)"
  export CGO_CFLAGS="-isysroot $(xcrun --sdk iphoneos --show-sdk-path) -arch arm64 -miphoneos-version-min=15.0"
  export CGO_LDFLAGS="$CGO_CFLAGS"
  ;;
esac
exec go build -trimpath -buildmode=c-archive -o "$output" .
