#!/bin/sh
# きなこプレイヤーPC: Linux から Windows x64 NSIS インストーラーを作る
# electron-builder の NSIS ターゲットは Linux では wine が必要なため、
# win-unpacked を作ってから自前スクリプト build/installer.nsi を
# electron-builder キャッシュ同梱の Linux 版 makensis でコンパイルする。
set -e
cd "$(dirname "$0")"
export npm_config_cache="${npm_config_cache:-$HOME/workspace/toolchain/npm-cache}"
export ELECTRON_CACHE="${ELECTRON_CACHE:-$HOME/workspace/toolchain/electron-cache}"
export ELECTRON_BUILDER_CACHE="${ELECTRON_BUILDER_CACHE:-$HOME/workspace/toolchain/electron-builder-cache}"
export NODE_OPTIONS="${NODE_OPTIONS:---max-old-space-size=512}"
# makensis は C ロケールだと日本語パスで落ちる
export LC_ALL=C.UTF-8
export LANG=C.UTF-8
if [ ! -d node_modules ]; then
  npm install --no-audit --no-fund
fi
VERSION=$(node -p "require('./package.json').version")
npx electron-builder --win dir --x64
MAKENSIS=$(ls "$ELECTRON_BUILDER_CACHE"/nsis/nsis-*/linux/makensis 2>/dev/null | head -1)
if [ -z "$MAKENSIS" ]; then
  echo "makensis が見つからない（electron-builder キャッシュを確認して）" >&2
  exit 1
fi
NSISDIR=$(dirname "$(dirname "$MAKENSIS")") "$MAKENSIS" -V2 \
  -DAPP_DIR="$PWD/dist/win-unpacked" \
  -DOUT_FILE="$PWD/dist/kinako-player-pc-v$VERSION-setup.exe" \
  -DVERSION="$VERSION" \
  build/installer.nsi
echo "built: dist/kinako-player-pc-v$VERSION-setup.exe"
