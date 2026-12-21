#!/bin/bash
# 实机探测。车机用 adb 连上以后在电脑上跑一遍，把要先确认的事一次问完。
#
# 只读：不改车机上的任何设置，不往车机上放任何文件，不发任何会让仪表、HUD 有反应的东西。
# 结果只存在电脑上（默认 docs/probe/<时间>/，这个目录不进仓库；里面有车机的序列号、蓝牙地址这类信息）。
#
#   tools/probe.sh                 探测，结果放到 docs/probe/<时间>/
#   tools/probe.sh --out <目录>    结果放到指定目录
#   tools/probe.sh --pull          另外把系统库、框架、系统程序拉到电脑上（几百兆，给静态分析用）
#
# 多台设备时用 ANDROID_SERIAL 指定；adb 不在 PATH 里时用 ADB 指定。

set -u

ADB=${ADB:-adb}
if ! command -v "$ADB" >/dev/null 2>&1; then ADB="$HOME/Library/Android/sdk/platform-tools/adb"; fi
OUT=""
PULL=0
while [ $# -gt 0 ]; do
    case "$1" in
        --out) OUT="$2"; shift 2 ;;
        --pull) PULL=1; shift ;;
        *) echo "不认识的参数：$1" >&2; exit 2 ;;
    esac
done
[ -n "$OUT" ] || OUT="$(cd "$(dirname "$0")/.." && pwd)/docs/probe/$(date +%Y%m%d-%H%M%S)"

if [ "$("$ADB" get-state 2>/dev/null)" != "device" ]; then
    echo "没有连上车机：adb devices 里看不到设备。" >&2
    exit 1
fi
mkdir -p "$OUT" || exit 1

# 在车机上跑一段命令，输出存成电脑上的一个文件。命令出错也接着往下跑，错误信息一起存下来。
ask() {
    local name="$1"; shift
    printf '· %s\n' "$name"
    "$ADB" shell "$1" </dev/null >"$OUT/$name.txt" 2>&1
}

PKG=com.gtmc.app.fengyunyx.b819

# ---------------------------------------------------------------- 基本情况
ask 00-props 'getprop'
ask 00-basic 'id; uname -a; uptime; wm size; wm density; head -12 /proc/cpuinfo; head -4 /proc/meminfo; df /data /system 2>&1'
ask 00-bootclasspath 'echo $BOOTCLASSPATH | tr ":" "\n"'
ask 00-services 'service list'
ask 00-processes 'ps -A 2>/dev/null || ps'
ask 00-packages 'pm list packages -f'

# ---------------------------------------------------------------- root 通道
ask 01-root 'ls -l /system/bin/PFileSDOperator 2>&1; service check pioneer.pfilesdoperator; (ps -A 2>/dev/null || ps) | grep -i pfile'

# ---------------------------------------------------------------- 蓝牙
ask 02-bluetooth '
ls -l /dev/ttymxc* /dev/hci* /dev/rfkill 2>&1
ls -l /dev/socket/ 2>&1
grep -i blue /proc/net/protocols
for r in /sys/class/rfkill/*; do echo "$r: $(cat $r/name) $(cat $r/type) $(cat $r/state)"; done
ls /sys/class/bluetooth 2>&1
for p in $( (ps -A 2>/dev/null || ps) | grep -i -E "blueforce|bluetoothd|btserver" | while read u pid rest; do echo $pid; done); do
    echo "== 进程 $p $(cat /proc/$p/cmdline 2>/dev/null | tr "\0" " ")"; ls -l /proc/$p/fd 2>&1
done'

# ---------------------------------------------------------------- 鉴权芯片（只看节点，不读芯片：读要先改权限）
ask 03-chip '
ls -l /dev/i2c-* 2>&1
stat -c "%n %a %U:%G" /dev/i2c-* 2>&1
for d in /sys/bus/i2c/devices/*; do echo "$d: $(cat $d/name 2>/dev/null)"; done'

# ---------------------------------------------------------------- Wi-Fi
ask 04-wifi '
ip link
ls -l /system/bin/hostapd /system/bin/hw/hostapd /system/bin/wpa_supplicant /system/bin/hw/wpa_supplicant /system/bin/dnsmasq /system/bin/iw /system/xbin/iw /system/bin/iwconfig /system/bin/wl 2>&1
ls -l /system/etc/wifi /system/etc/firmware /system/vendor/firmware /vendor/firmware 2>&1
lsmod 2>&1
cat /sys/module/bcmdhd/parameters/firmware_path /sys/module/dhd/parameters/firmware_path 2>&1
echo "== iw"; iw dev 2>&1; iw reg get 2>&1; iw list 2>&1
echo "== dumpsys wifi"; dumpsys wifi | head -60'

# ---------------------------------------------------------------- 先锋类库：在不在启动类路径里，对应的本地库在不在
ask 05-classes '
ls -l /system/framework /system/framework/arm 2>&1
for c in MeterService/MeterServiceController widget/MiscManager/MiscController handler/GpsChipsController widget/SettingServer/SettingServerController KeyManager/KeyManagerController bluetooth/BluetoothAdapter; do
    echo "== jp/pioneer/ceam/$c"
    grep -l "jp/pioneer/ceam/$c" /system/framework/*.jar /system/framework/arm/*.oat /system/framework/oat/arm/*.odex 2>/dev/null
done
echo "== 本地库"
ls -l /system/lib/libmeterservice_jni.so /system/lib/libmiscmanager_jni.so /system/lib/libGpsChipsController_JNI.so /system/lib/libsettingserver_jni.so /system/lib/libblueforce_jni.so /system/lib/libblueforce.so 2>&1'

# ---------------------------------------------------------------- 仪表、方控、昼夜经过的那个服务
ask 06-thirdparty '
dumpsys package jp.pioneer.ceam.thirdpartyservice | grep -i -E "AUTONAVI|PALCore|versionName|codePath|userId=" | head -40
dumpsys activity services jp.pioneer.ceam.thirdpartyservice | head -60'

# ---------------------------------------------------------------- 系统栏
ask 07-bars '
settings get global policy_control
dumpsys window windows | grep -E "Window #|mFrame=|ty=|StatusBar|NavigationBar"'

# ---------------------------------------------------------------- 系统库：加解密、Opus
ask 08-libs '
ls -l /system/lib/libcrypto.so /system/lib/libssl.so /system/lib/libopus.so 2>&1
echo "== 公开库名单"; cat /system/etc/public.libraries.txt /vendor/etc/public.libraries.txt 2>&1
echo "== 要用的函数（数字是出现次数，0 就是没有）"
for s in EVP_aead_chacha20_poly1305 EVP_AEAD_CTX_seal X25519 ED25519_sign ED25519_verify HMAC_Init_ex AES_ctr128_encrypt; do echo "libcrypto $s $(grep -c $s /system/lib/libcrypto.so)"; done
for s in opus_encoder_create opus_encode opus_encoder_ctl opus_decoder_create opus_decode; do echo "libopus $s $(grep -c $s /system/lib/libopus.so)"; done'

# ---------------------------------------------------------------- 编解码器
ask 09-codecs 'ls -l /system/etc/media_codecs*.xml /vendor/etc/media_codecs*.xml 2>&1; cat /system/etc/media_codecs*.xml /vendor/etc/media_codecs*.xml 2>/dev/null'

# ---------------------------------------------------------------- 网络：地址、路由、谁在听哪些端口、系统的服务发现
ask 10-net '
ip addr; ip rule; ip route show table all | head -80
echo "== 在听的端口"; netstat -ltnu 2>&1 || cat /proc/net/tcp /proc/net/udp
echo "== 服务发现"; (ps -A 2>/dev/null || ps) | grep -i mdns; service list | grep -i -E "mdns|servicediscovery"
cat /proc/sys/net/ipv6/conf/all/disable_ipv6'

# ---------------------------------------------------------------- 音频
ask 11-audio-flinger 'dumpsys media.audio_flinger'
ask 11-audio-policy 'dumpsys media.audio_policy'
ask 11-audio 'dumpsys audio | head -200; echo "== 声卡"; cat /proc/asound/cards /proc/asound/pcm 2>&1'
ask 11-audio-conf 'for f in /system/etc/audio_policy.conf /vendor/etc/audio_policy.conf /system/etc/audio_policy_configuration.xml /system/etc/audio_effects.conf /vendor/etc/audio_effects.conf; do echo "== $f"; cat $f 2>&1; done'

# ---------------------------------------------------------------- 包名：丰云悦享现在装在哪、谁会拉起它
ask 12-package "pm path $PKG; dumpsys package $PKG | head -80; echo '== 别处提到它的地方'; dumpsys package | grep -n -i fengyunyx | head -40"

# ---------------------------------------------------------------- 上电和恢复
ask 13-boot 'dumpsys activity broadcasts | grep -i -E "warp|EXTEND_ACTION|BOOT_COMPLETED" | head -40'

# ---------------------------------------------------------------- USB（有线投屏用）
ask 14-usb 'cat /sys/class/android_usb/android0/state 2>&1; getprop sys.usb.config; cat /sys/class/android_usb/android0/functions 2>/dev/null; ls /sys/bus/usb/drivers 2>&1; pm list features | grep -i usb'

# 当前画面：直接传到电脑上，车机上不落文件
printf '· %s\n' 15-screen
# 这台车机的 screencap 会先打印两行字再出图，把图前面的东西切掉
"$ADB" exec-out screencap -p </dev/null 2>/dev/null | python3 -c 'import sys
d = sys.stdin.buffer.read(); i = d.find(b"\x89PNG")
sys.stdout.buffer.write(d[i:] if i >= 0 else b"")' >"$OUT/15-screen.png"

if [ "$PULL" = 1 ]; then
    mkdir -p "$OUT/system"
    for d in /system/lib /system/framework /system/bin /system/etc /system/priv-app/ThirdPartyService /system/app/setting /vendor; do
        printf '· 拉取 %s\n' "$d"
        "$ADB" pull "$d" "$OUT/system$d" </dev/null >>"$OUT/pull.log" 2>&1
    done
fi

# ---------------------------------------------------------------- 小结：每一项一行，细节看对应的文件
has() { grep -q -E "$2" "$OUT/$1.txt" 2>/dev/null; }
first() { grep -m1 -E "$2" "$OUT/$1.txt" 2>/dev/null | tr -s ' ' | cut -c1-110; }
prop() { sed -n "s/^\\[$1\\]: \\[\\(.*\\)\\]\$/\\1/p" "$OUT/00-props.txt" | head -1; }
yn() { if "$@"; then echo 有; else echo 没有; fi; }
class() { awk -v c="== jp/pioneer/ceam/$1" '$0==c{f=1;next} /^== /{f=0} f&&NF{n++} END{print (n?"在":"不在")}' "$OUT/05-classes.txt"; }
port() { if grep -q -E "[:.]$1[[:space:]]" "$OUT/10-net.txt"; then echo 被占; else echo 空着; fi; }
{
    echo "车机：$(prop ro.product.model)，Android $(prop ro.build.version.release)，固件 $(prop ro.build.display.id)"
    echo "屏幕：$(grep -m1 'Physical size' "$OUT/00-basic.txt") $(grep -m1 'Physical density' "$OUT/00-basic.txt")"
    echo "adb 身份：$(grep -m1 '^uid=' "$OUT/00-basic.txt" | cut -c1-60)"
    echo
    echo "root 通道：原厂程序$(yn has 01-root '^-.*PFileSDOperator')，服务$(yn has 01-root 'Service pioneer.pfilesdoperator: found')"
    echo "蓝牙：服务 $(grep -c -i blue "$OUT/00-services.txt") 个，进程 $(grep -c -i -E 'blueforce|bluetooth' "$OUT/00-processes.txt") 个（占用的设备见 02-bluetooth.txt）"
    echo "鉴权芯片节点：$(first 03-chip '^/dev/i2c-1 ')"
    echo "Wi-Fi：hostapd $(yn has 04-wifi '^-.*/hostapd$')，dnsmasq $(yn has 04-wifi '^-.*/dnsmasq$')，iw $(yn has 04-wifi '^-.*/iw$')；接口：$(grep -o -E '^[0-9]+: [a-z0-9]+' "$OUT/04-wifi.txt" | cut -d' ' -f2 | tr '\n' ' ')"
    echo "先锋类库在启动类路径里：仪表 $(class MeterService/MeterServiceController)，昼夜 $(class widget/MiscManager/MiscController)，车速 $(class handler/GpsChipsController)，设置 $(class widget/SettingServer/SettingServerController)，按键 $(class KeyManager/KeyManagerController)，蓝牙 $(class bluetooth/BluetoothAdapter)"
    echo "先锋本地库：仪表 $(yn has 05-classes '^-.*libmeterservice_jni.so')，昼夜 $(yn has 05-classes '^-.*libmiscmanager_jni.so')，车速 $(yn has 05-classes '^-.*libGpsChipsController_JNI.so')"
    echo "方控、昼夜、车速的服务：$(yn has 06-thirdparty 'PALCore')（com.tencent.tai.pal.PALCore）；听高德广播 $(yn has 06-thirdparty 'AUTONAVI')"
    echo "系统栏：沉浸设置 = $(head -1 "$OUT/07-bars.txt")"
    echo "系统库：libcrypto $(yn has 08-libs '^-.*libcrypto.so')，libopus $(yn has 08-libs '^-.*libopus.so')；缺的函数：$(grep -E '^lib(crypto|opus) [A-Za-z0-9_]+ 0$' "$OUT/08-libs.txt" | cut -d' ' -f2 | tr '\n' ' ')"
    echo "H.264 硬解：$(grep -o -E 'MediaCodec name="[^"]*"[^>]*type="video/avc"' "$OUT/09-codecs.txt" | grep -v -i -E 'encoder|google' | head -1)"
    echo "AAC 解码：$(grep -o -E 'MediaCodec name="[^"]*"[^>]*type="audio/mp4a-latm"' "$OUT/09-codecs.txt" | grep -v -i encoder | head -1)"
    echo "端口：7000 $(port 7000)，8989 $(port 8989)，5353 $(port 5353)，67 $(port 67)"
    echo "系统的服务发现进程：$(yn has 10-net 'mdnsd')"
    echo "音频输出：$(grep -m3 -i -E 'sample rate' "$OUT/11-audio-flinger.txt" | tr -s ' ' | tr '\n' ';')"
    echo "音频处理：挂着的音效 $(grep -c -i -E 'effect name|Effect ID' "$OUT/11-audio-flinger.txt") 处（见 11-audio-flinger.txt、11-audio-conf.txt）"
    echo "丰云悦享：$(first 12-package '^package:')"
    echo "USB：$(head -2 "$OUT/14-usb.txt" | tr '\n' ' ')"
} >"$OUT/summary.txt"

echo
cat "$OUT/summary.txt"
echo
echo "完整结果在 $OUT"
