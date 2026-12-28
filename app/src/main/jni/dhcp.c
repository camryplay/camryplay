/*
 * 极小的 DHCP 服务，只给连上 CarPlay 热点的手机发地址。
 *
 * 用法：dhcp <接口> <本机地址> <起始地址> <个数> <租期秒> <app 的 unix socket 路径>
 *
 * - 只发地址、掩码、租期，不发网关和 DNS，手机才会继续用蜂窝上网。
 * - 单线程，阻塞在 poll 上，没有定时器，没有事可做时不占 CPU。
 * - 启动后连上 app 的 socket：发出租约时往里写一行「A 地址 MAC 主机名」；
 *   app 一没（退出、崩溃、被杀），连接就断，本程序跟着退出，不会留在系统里。
 */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_LEASES 200
#define OFFER_HOLD 10 /* 发了 OFFER 还没等到 REQUEST 时，地址先留这么多秒 */

enum { DISCOVER = 1, OFFER = 2, REQUEST = 3, DECLINE = 4, ACK = 5, NAK = 6, RELEASE = 7 };

struct lease {
    uint8_t mac[6];
    uint8_t used;
    int64_t expires; /* 秒 */
};

struct pool {
    uint32_t server; /* 本机地址，主机字节序 */
    uint32_t first;  /* 第一个可发的地址 */
    int count;
    uint32_t secs; /* 租期 */
    struct lease l[MAX_LEASES];
};

/* 处理完一个包后告诉调用方的事。 */
struct result {
    int type;      /* 回的是 OFFER / ACK / NAK；0 表示不回 */
    uint32_t ip;   /* 发给手机的地址 */
    uint32_t dest; /* 回包发到哪：0 表示广播 */
    uint8_t mac[6];
    char host[64];
};

static uint32_t rd32(const uint8_t *p) {
    return (uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3];
}

static void wr32(uint8_t *p, uint32_t v) {
    p[0] = v >> 24, p[1] = v >> 16, p[2] = v >> 8, p[3] = v;
}

static int owner(const struct pool *p, const uint8_t *mac) {
    for (int i = 0; i < p->count; i++)
        if (p->l[i].used && !memcmp(p->l[i].mac, mac, 6)) return i;
    return -1;
}

/*
 * 这台手机从哪个地址开始找空位。按硬件地址算，每次都一样：热点重起后我们不记得发过什么，而手机可能不重新要地址、
 * 接着用原来的。按先来后到发的话，会把它正用着的地址发给另一台，两台撞在一起，投屏连不上（iPhone 和 vivo 实测）。
 */
static int home(const struct pool *p, const uint8_t *mac) {
    uint32_t h = 2166136261u;
    for (int i = 0; i < 6; i++) h = (h ^ mac[i]) * 16777619u;
    return (int)((h ^ h >> 16) % (uint32_t)p->count);
}

static int is_free(const struct pool *p, int i, int64_t now) {
    return !p->l[i].used || p->l[i].expires <= now;
}

/* 发给这台手机的位置：已经有了就是原来的，否则从它自己的位置往后找空的。满了是 -1。 */
static int slot(const struct pool *p, const uint8_t *mac, int64_t now) {
    int at = owner(p, mac);
    if (at >= 0) return at;
    at = home(p, mac);
    for (int i = 0; i < p->count; i++, at = (at + 1) % p->count)
        if (is_free(p, at, now)) return at;
    return -1;
}

static void take(struct pool *p, int i, const uint8_t *mac, int64_t expires) {
    int old = owner(p, mac);
    if (old >= 0 && old != i) p->l[old].used = 0;
    memcpy(p->l[i].mac, mac, 6);
    p->l[i].used = 1;
    p->l[i].expires = expires;
}

static uint8_t *opt(uint8_t *o, int code, int len, uint32_t v) {
    *o++ = code, *o++ = len;
    if (len == 1) *o++ = v;
    else wr32(o, v), o += 4;
    return o;
}

/*
 * 处理一个收到的包，回包写进 out（至少 300 字节）。返回回包长度，0 表示不回。
 * 包来自网络，每个长度都要查。
 */
static int dhcp_handle(struct pool *p, const uint8_t *in, int n, uint8_t *out, int64_t now, struct result *res) {
    memset(res, 0, sizeof *res);
    if (n < 240 || in[0] != 1 || in[1] != 1 || in[2] != 6) return 0;
    if (in[236] != 99 || in[237] != 130 || in[238] != 83 || in[239] != 99) return 0;
    if (rd32(in + 24) != 0) return 0; /* 不处理中继过来的包 */

    int type = 0, has_id = 0;
    uint32_t want = 0, id = 0;
    for (int i = 240; i < n;) {
        int code = in[i];
        if (code == 255) break;
        if (code == 0) {
            i++;
            continue;
        }
        if (i + 2 > n) return 0;
        int len = in[i + 1];
        const uint8_t *v = in + i + 2;
        if (i + 2 + len > n) return 0;
        if (code == 53 && len == 1) type = v[0];
        else if (code == 50 && len == 4) want = rd32(v);
        else if (code == 54 && len == 4) id = rd32(v), has_id = 1;
        else if (code == 12) {
            int k = len < 63 ? len : 63;
            for (int j = 0; j < k; j++) res->host[j] = v[j] < 0x20 || v[j] == 0x7f ? '_' : v[j];
            res->host[k] = 0;
        }
        i += 2 + len;
    }

    const uint8_t *mac = in + 28;
    uint32_t ciaddr = rd32(in + 12);
    int idx = -1, reply = 0;

    if (type == DISCOVER) {
        idx = slot(p, mac, now);
        if (idx < 0) return 0; /* 地址发完了 */
        if (is_free(p, idx, now)) take(p, idx, mac, now + OFFER_HOLD);
        reply = OFFER;
    } else if (type == REQUEST) {
        if (has_id && id != p->server) {
            /* 手机选了别的服务器 */
            idx = owner(p, mac);
            if (idx >= 0) p->l[idx].used = 0;
            return 0;
        }
        if (!want) want = ciaddr;
        if (want >= p->first && want - p->first < (uint32_t)p->count) {
            idx = (int)(want - p->first);
            if (owner(p, mac) != idx && !is_free(p, idx, now)) idx = -1;
            /* 重新连上来、直接要回以前的地址：不是该它用的就让它重新要，那个地址可能有另一台正用着 */
            else if (!has_id && !ciaddr && idx != slot(p, mac, now)) idx = -1;
        }
        if (idx >= 0) {
            take(p, idx, mac, now + p->secs);
            reply = ACK;
        } else {
            reply = NAK;
        }
    } else if (type == RELEASE || type == DECLINE) {
        idx = owner(p, mac);
        if (idx >= 0) p->l[idx].used = 0;
        return 0;
    } else {
        return 0;
    }

    memset(out, 0, 300);
    out[0] = 2, out[1] = 1, out[2] = 6;
    memcpy(out + 4, in + 4, 4);    /* 事务号 */
    memcpy(out + 10, in + 10, 2);  /* 标志 */
    memcpy(out + 28, in + 28, 16); /* 手机的硬件地址 */
    out[236] = 99, out[237] = 130, out[238] = 83, out[239] = 99;
    uint8_t *o = out + 240;
    o = opt(o, 53, 1, reply);
    o = opt(o, 54, 4, p->server);
    if (reply != NAK) {
        uint32_t ip = p->first + idx;
        if (reply == ACK) memcpy(out + 12, in + 12, 4);
        wr32(out + 16, ip);
        o = opt(o, 51, 4, p->secs);
        o = opt(o, 58, 4, p->secs / 2);
        o = opt(o, 59, 4, p->secs / 8 * 7);
        o = opt(o, 1, 4, 0xffffff00);
        res->ip = ip;
        /*
         * 单独发给它，除非它说只收得到广播。手机断开热点马上又连上来时，广播常常到不了它
         * （vivo 从 iPhone 切回来实测：要了五次、我们回了五次，一次没收到，14 秒后放弃）。
         */
        if (ciaddr == ip || !(in[10] & 0x80)) res->dest = ip;
    }
    *o++ = 255;
    res->type = reply;
    memcpy(res->mac, mac, 6);
    return 300;
}

#ifndef DHCP_TEST

#include <arpa/inet.h>
#include <errno.h>
#include <net/if.h>
#include <net/if_arp.h>
#include <netinet/in.h>
#include <poll.h>
#include <signal.h>
#include <sys/ioctl.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <time.h>
#include <unistd.h>

static void die(const char *what) {
    fprintf(stderr, "dhcp: %s: %s\n", what, strerror(errno));
    exit(1);
}

static uint32_t addr(const char *s) {
    struct in_addr a;
    if (inet_pton(AF_INET, s, &a) != 1) {
        fprintf(stderr, "dhcp: 地址不对: %s\n", s);
        exit(2);
    }
    return ntohl(a.s_addr);
}

int main(int argc, char **argv) {
    if (argc != 7) {
        fprintf(stderr, "用法: %s <接口> <本机地址> <起始地址> <个数> <租期秒> <unix socket 路径>\n", argv[0]);
        return 2;
    }
    static struct pool p;
    p.server = addr(argv[2]);
    p.first = addr(argv[3]);
    p.count = atoi(argv[4]);
    p.secs = (uint32_t)atoi(argv[5]);
    if (p.count < 1 || p.count > MAX_LEASES || p.secs < 60) {
        fprintf(stderr, "dhcp: 个数要在 1–%d，租期不少于 60 秒\n", MAX_LEASES);
        return 2;
    }
    signal(SIGPIPE, SIG_IGN);

    /* 先连上 app。连不上就不起来，免得没人管。 */
    int app = socket(AF_UNIX, SOCK_STREAM | SOCK_CLOEXEC, 0);
    struct sockaddr_un un = {.sun_family = AF_UNIX};
    if (strlen(argv[6]) >= sizeof un.sun_path) return 2;
    strcpy(un.sun_path, argv[6]);
    if (app < 0 || connect(app, (struct sockaddr *)&un, sizeof un) < 0) die("连不上 app");

    int s = socket(AF_INET, SOCK_DGRAM | SOCK_CLOEXEC, 0);
    int on = 1;
    if (s < 0) die("socket");
    setsockopt(s, SOL_SOCKET, SO_REUSEADDR, &on, sizeof on);
    if (setsockopt(s, SOL_SOCKET, SO_BROADCAST, &on, sizeof on) < 0) die("SO_BROADCAST");
    if (setsockopt(s, SOL_SOCKET, SO_BINDTODEVICE, argv[1], strlen(argv[1]) + 1) < 0) die("绑不到接口");
    struct sockaddr_in me = {.sin_family = AF_INET, .sin_port = htons(67)};
    if (bind(s, (struct sockaddr *)&me, sizeof me) < 0) die("占不了 67 端口");

    struct pollfd fds[2] = {{.fd = s, .events = POLLIN}, {.fd = app, .events = POLLIN}};
    uint8_t in[1500], out[300];
    char line[128];
    for (;;) {
        if (poll(fds, 2, -1) < 0) {
            if (errno == EINTR) continue;
            die("poll");
        }
        /* app 不会往这条连接里写东西：有动静就是它没了。 */
        if (fds[1].revents) return 0;
        if (!(fds[0].revents & POLLIN)) continue;
        int n = (int)recv(s, in, sizeof in, 0);
        if (n <= 0) continue;
        struct timespec ts;
        clock_gettime(CLOCK_BOOTTIME, &ts);
        struct result r;
        int len = dhcp_handle(&p, in, n, out, ts.tv_sec, &r);
        if (!len) continue;
        struct sockaddr_in to = {.sin_family = AF_INET, .sin_port = htons(68)};
        to.sin_addr.s_addr = INADDR_BROADCAST;
        if (r.dest) {
            /* 它还没有地址，答不了「这个地址是谁」：先替它记进内核的地址表，dnsmasq 也是这样发的 */
            struct arpreq q = {.arp_flags = ATF_COM};
            struct sockaddr_in *pa = (struct sockaddr_in *)&q.arp_pa;
            pa->sin_family = AF_INET;
            pa->sin_addr.s_addr = htonl(r.dest);
            q.arp_ha.sa_family = ARPHRD_ETHER;
            memcpy(q.arp_ha.sa_data, r.mac, 6);
            strncpy(q.arp_dev, argv[1], sizeof q.arp_dev - 1);
            if (ioctl(s, SIOCSARP, &q) == 0) to.sin_addr = pa->sin_addr;
        }
        sendto(s, out, len, 0, (struct sockaddr *)&to, sizeof to);
        if (r.type == ACK) {
            int k = snprintf(line, sizeof line, "A %u.%u.%u.%u %02x:%02x:%02x:%02x:%02x:%02x %s\n", r.ip >> 24, r.ip >> 16 & 255,
                             r.ip >> 8 & 255, r.ip & 255, r.mac[0], r.mac[1], r.mac[2], r.mac[3], r.mac[4], r.mac[5], r.host);
            if (write(app, line, k) < 0) return 0;
        }
    }
}

#endif
