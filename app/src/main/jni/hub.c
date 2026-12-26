/*
 * 让原厂不再把 USB 口自己当成插上来的集线器，弹「不支持HUB」。
 *
 * connectmanager 收内核的插拔通知，按路径认是哪个口子。第一个口子只比到 usb1，口子自带的根集线器（usb1/1-0:1.0）
 * 也算进去了。开机时根集线器登记得比它早，它看不到；我们重新加载 USB 驱动，根集线器又登记一次，它就报集线器。
 * 改成比到 usb1/1-1，也就是真正插在口子上的东西：手机、U 盘、真的集线器照样认。
 *
 * - 只动内存，connectmanager 或车机重启后回到原样。不影响别的，所以用完不改回去。
 * - 两处先全部核对，对不上就什么都不动；已经改过就不写，可以放心重复跑。
 * - 先换字符串的位置，再加长度：只换了位置时比的还是同样的 61 个字节，哪一刻被用到都不会错，不用叫停它。
 */
#include "hub.h"

#if defined(__arm__)
#define _GNU_SOURCE
#include <dirent.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>

#define SERVER "/system/bin/connectmanager"

/* 下面的位置都是程序文件里的，程序的第一段从 0 算起，文件和内存一样。 */
#define CODE 0x1151c    /* ldr r1,[字符串]；mov r0,r4；movs r2,#长度；add r1,pc；blx strncmp */
#define LENGTH 0x11520
#define POINTER 0x11618 /* 字符串离 0x11526 多远 */
#define FROM 0x11526
#define SHORT_AT 0x2c735
#define LONG_AT 0x23f4c /* 原厂自己的 /sys/devices/…/usb1/1-1，跳过 /sys */
#define PORT "/devices/soc0/soc/2100000.aips-bus/2184000.usb/ci_hdrc.0/usb1"
#define LONG PORT "/1-1"

static pid_t find_server(void) {
    DIR *d = opendir("/proc");
    struct dirent *e;
    pid_t found = 0;
    if (!d) return 0;
    while (!found && (e = readdir(d))) {
        char link[64], exe[64];
        pid_t pid = atoi(e->d_name);
        if (pid <= 0) continue;
        snprintf(link, sizeof link, "/proc/%d/exe", pid);
        ssize_t n = readlink(link, exe, sizeof exe);
        if (n == (ssize_t)strlen(SERVER) && !memcmp(exe, SERVER, n)) found = pid;
    }
    closedir(d);
    return found;
}

/* 程序从哪个地址开始映射。 */
static uint32_t mapped_at(pid_t pid) {
    char path[64], line[512];
    uint32_t at = 0;
    snprintf(path, sizeof path, "/proc/%d/maps", pid);
    FILE *f = fopen(path, "re");
    if (!f) return 0;
    while (!at && fgets(line, sizeof line, f)) {
        unsigned long start, offset;
        char name[256] = "";
        if (sscanf(line, "%lx-%*x %*s %lx %*s %*s %255s", &start, &offset, name) < 3) continue;
        if (offset == 0 && !strcmp(name, SERVER)) at = start;
    }
    fclose(f);
    return at;
}

static int same(int mem, uint32_t at, const void *want, size_t n) {
    uint8_t now[80];
    return n <= sizeof now && pread64(mem, now, n, at) == (ssize_t)n && !memcmp(now, want, n);
}

static int poke(int mem, uint32_t at, const void *b, size_t n) {
    return same(mem, at, b, n) || (pwrite64(mem, b, n, at) == (ssize_t)n && same(mem, at, b, n));
}

const char *hub_patch(void) {
    static const uint8_t HEAD[4] = {0x3e, 0x49, 0x20, 0x46}, TAIL[3] = {0x22, 0x79, 0x44};
    static const uint32_t OLD_AT = SHORT_AT - FROM, NEW_AT = LONG_AT - FROM;
    static const uint8_t OLD_N = sizeof PORT - 1, NEW_N = sizeof LONG - 1;
    char path[64];
    pid_t pid = find_server();
    uint32_t base = pid ? mapped_at(pid) : 0;
    if (!base) return "集线器误报没改：找不到 connectmanager";
    snprintf(path, sizeof path, "/proc/%d/mem", pid);
    int mem = open(path, O_RDWR | O_CLOEXEC);
    if (mem < 0) return "集线器误报没改：读不了 connectmanager 的内存";

    int moved = same(mem, base + POINTER, &NEW_AT, 4), longer = same(mem, base + LENGTH, &NEW_N, 1);
    const char *said = "集线器误报没改：不认识这一版 connectmanager";
    if (same(mem, base + CODE, HEAD, sizeof HEAD) && same(mem, base + LENGTH + 1, TAIL, sizeof TAIL) &&
        same(mem, base + SHORT_AT, PORT, sizeof PORT) && same(mem, base + LONG_AT, LONG, sizeof LONG) &&
        (moved || same(mem, base + POINTER, &OLD_AT, 4)) && ((moved && longer) || same(mem, base + LENGTH, &OLD_N, 1))) {
        if (moved && longer) said = "集线器误报早就改好了";
        else if (poke(mem, base + POINTER, &NEW_AT, 4) && poke(mem, base + LENGTH, &NEW_N, 1)) said = "集线器误报改好了";
        else said = "集线器误报没改：写不进去";
    }
    close(mem);
    return said;
}

#else

/* 调试版安装包里另一种处理器的那一份：只为这台车机写，别处不做事。 */
const char *hub_patch(void) {
    return "集线器误报没改：不是这台车机";
}

#endif
