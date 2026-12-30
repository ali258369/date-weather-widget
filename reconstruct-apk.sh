#!/usr/bin/env bash
# 从仓库内的 base64 分片复原 dateweather-1.2.apk，并打印 MD5 供核对。
# 期望 MD5：af254f615e15001bac19e5e47207efa0
set -euo pipefail

BASE="https://raw.githubusercontent.com/ali258369/date-weather-widget/main/apk"
ORDER=(
  dateweather-1.2.apk.b64.00
  parts/p00.b64 parts/p01.b64 parts/p02.b64 parts/p03.b64 parts/p04.b64
  parts/p05.b64 parts/p06.b64 parts/p07.b64 parts/p08.b64
  parts2/p09a.b64 parts2/p09b.b64
  parts/p10.b64 parts/p11.b64
  parts2/p12a.b64 parts2/p12b.b64
  parts/p13.b64
)

: > /tmp/dw-$$.b64
for f in "${ORDER[@]}"; do
  curl -fsSL "$BASE/$f" >> /tmp/dw-$$.b64
done

base64 -d /tmp/dw-$$.b64 > dateweather-1.2.apk
rm -f /tmp/dw-$$.b64

echo "已生成 dateweather-1.2.apk"
echo "MD5: $(md5sum dateweather-1.2.apk | cut -d' ' -f1)"
echo "期望: af254f615e15001bac19e5e47207efa0"
