/* dhcp.c 里收发包逻辑的测试，在电脑上跑：cc -o t dhcp_test.c && ./t */
#define DHCP_TEST
#include "dhcp.c"

#include <assert.h>
#include <sys/mman.h>
#include <unistd.h>

/* 把包贴着一页不可读的内存放，处理时多读一个字节就会当场崩掉。 */
static int guarded(struct pool *p, const uint8_t *in, int n, uint8_t *out, int64_t now, struct result *r) {
    static uint8_t *page;
    long size = sysconf(_SC_PAGESIZE);
    if (!page) {
        page = mmap(NULL, 2 * size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANON, -1, 0);
        assert(page != MAP_FAILED && !mprotect(page + size, size, PROT_NONE));
    }
    assert(n <= size);
    memcpy(page + size - n, in, n);
    return dhcp_handle(p, page + size - n, n, out, now, r);
}
#define dhcp_handle guarded

static const uint8_t A[6] = {2, 0, 0, 0, 0, 0xa}, B[6] = {2, 0, 0, 0, 0, 0xb}, C[6] = {2, 0, 0, 0, 0, 0xc};
#define SERVER 0xc0a83201u /* 192.168.50.1 */
#define FIRST 0xc0a83202u

/* 造一个请求包。want / id / ciaddr 为 0 表示不带。 */
static int packet(uint8_t *b, const uint8_t *mac, int type, uint32_t want, uint32_t id, uint32_t ciaddr, const char *host) {
    memset(b, 0, 600);
    b[0] = 1, b[1] = 1, b[2] = 6;
    wr32(b + 4, 0x11223344);
    wr32(b + 12, ciaddr);
    memcpy(b + 28, mac, 6);
    b[236] = 99, b[237] = 130, b[238] = 83, b[239] = 99;
    uint8_t *o = b + 240;
    o = opt(o, 53, 1, type);
    if (want) o = opt(o, 50, 4, want);
    if (id) o = opt(o, 54, 4, id);
    if (host) {
        *o++ = 12, *o++ = strlen(host);
        memcpy(o, host, strlen(host)), o += strlen(host);
    }
    *o++ = 255;
    return (int)(o - b);
}

/* 在回包里找一个选项，返回值的位置；没有返回 NULL。 */
static const uint8_t *find(const uint8_t *out, int code) {
    for (int i = 240; i < 300 && out[i] != 255;) {
        if (out[i] == code) return out + i + 2;
        i += 2 + out[i + 1];
    }
    return NULL;
}

int main(void) {
    struct pool p = {.server = SERVER, .first = FIRST, .count = 2, .secs = 3600};
    struct result r;
    uint8_t in[600], out[300];
    int n;

    /* 正常的四步：DISCOVER → OFFER → REQUEST → ACK */
    n = packet(in, A, DISCOVER, 0, 0, 0, "iPhone");
    assert(dhcp_handle(&p, in, n, out, 100, &r) == 300);
    assert(r.type == OFFER && r.ip == FIRST && r.dest == FIRST); /* 单独发给它 */
    in[10] = 0x80;                                               /* 它说只收得到广播 */
    assert(dhcp_handle(&p, in, n, out, 100, &r) == 300 && r.type == OFFER && r.dest == 0);
    assert(out[0] == 2 && rd32(out + 4) == 0x11223344 && rd32(out + 16) == FIRST && !memcmp(out + 28, A, 6));
    assert(find(out, 53)[0] == OFFER && rd32(find(out, 54)) == SERVER);
    assert(rd32(find(out, 51)) == 3600 && rd32(find(out, 1)) == 0xffffff00);
    assert(!find(out, 3) && !find(out, 6)); /* 不发网关和 DNS */
    n = packet(in, A, REQUEST, FIRST, SERVER, 0, "iPhone\n15");
    assert(dhcp_handle(&p, in, n, out, 101, &r) == 300);
    assert(r.type == ACK && r.ip == FIRST && !memcmp(r.mac, A, 6) && !strcmp(r.host, "iPhone_15"));
    assert(find(out, 53)[0] == ACK && rd32(out + 16) == FIRST);

    /* 同一台手机再来，还是原来的地址；第二台拿下一个；第三台没有了 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&p, in, n, out, 200, &r) && r.ip == FIRST);
    n = packet(in, B, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&p, in, n, out, 200, &r) && r.ip == FIRST + 1);
    n = packet(in, C, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&p, in, n, out, 201, &r) == 0);
    /* B 只拿到 OFFER 没来 REQUEST，10 秒后地址让给 C */
    assert(dhcp_handle(&p, in, n, out, 211, &r) && r.ip == FIRST + 1 && r.type == OFFER);

    /* 要别人的地址、要网段外的地址：NAK，广播 */
    n = packet(in, C, REQUEST, FIRST, 0, 0, NULL);
    assert(dhcp_handle(&p, in, n, out, 212, &r) == 300 && r.type == NAK && r.dest == 0);
    assert(find(out, 53)[0] == NAK && rd32(out + 16) == 0 && !find(out, 51));
    n = packet(in, C, REQUEST, 0x0a000005, 0, 0, NULL);
    assert(dhcp_handle(&p, in, n, out, 212, &r) == 300 && r.type == NAK);

    /* 续租：手机已经在用这个地址，直接回给它 */
    n = packet(in, A, REQUEST, 0, 0, FIRST, NULL);
    assert(dhcp_handle(&p, in, n, out, 300, &r) == 300 && r.type == ACK && r.dest == FIRST);
    assert(rd32(out + 12) == FIRST);

    /* 服务重启后租约表是空的，手机直接要回原来的地址：给 */
    struct pool q = {.server = SERVER, .first = FIRST, .count = 2, .secs = 3600};
    n = packet(in, B, REQUEST, FIRST + 1, 0, 0, NULL);
    assert(dhcp_handle(&q, in, n, out, 10, &r) == 300 && r.type == ACK && r.ip == FIRST + 1);

    /* 手机选了别的服务器：不回，并把留给它的地址放掉 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&q, in, n, out, 20, &r) && r.ip == FIRST);
    n = packet(in, A, REQUEST, FIRST, 0x0a000001, 0, NULL);
    assert(dhcp_handle(&q, in, n, out, 21, &r) == 0 && owner(&q, A) < 0);

    /* RELEASE 放掉地址；租约过期后别人可以用 */
    n = packet(in, B, RELEASE, 0, SERVER, FIRST + 1, NULL);
    assert(dhcp_handle(&q, in, n, out, 30, &r) == 0 && owner(&q, B) < 0);
    n = packet(in, A, REQUEST, FIRST, SERVER, 0, NULL);
    assert(dhcp_handle(&q, in, n, out, 40, &r) && r.type == ACK);
    n = packet(in, C, REQUEST, FIRST, SERVER, 0, NULL);
    assert(dhcp_handle(&q, in, n, out, 41, &r) && r.type == NAK);
    assert(dhcp_handle(&q, in, n, out, 40 + 3600, &r) && r.type == ACK && r.ip == FIRST);

    /* 热点重起，租约都忘了：先来的那台拿不到另一台正用着的地址，直接来要也不给 */
    static const uint8_t X[6] = {0xc6, 7, 0x72, 1, 0xf2, 0x2f}, V[6] = {6, 0x1f, 0xb8, 0xf6, 0x23, 0xd7};
    struct pool s = {.server = SERVER, .first = FIRST, .count = 200, .secs = 3600}, t = s;
    n = packet(in, X, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&s, in, n, out, 10, &r) && r.type == OFFER);
    uint32_t x = r.ip;
    n = packet(in, V, REQUEST, x, 0, 0, NULL);
    assert(dhcp_handle(&t, in, n, out, 10, &r) && r.type == NAK);
    n = packet(in, V, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&t, in, n, out, 10, &r) && r.ip != x);
    n = packet(in, X, REQUEST, x, 0, 0, NULL);
    assert(dhcp_handle(&t, in, n, out, 11, &r) && r.type == ACK && r.ip == x);

    /* 坏包一律不回，也不越界 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    assert(dhcp_handle(&p, in, 239, out, 400, &r) == 0);          /* 太短 */
    in[236] = 0;
    assert(dhcp_handle(&p, in, n, out, 400, &r) == 0);            /* 标记不对 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    in[0] = 2;
    assert(dhcp_handle(&p, in, n, out, 400, &r) == 0);            /* 不是请求 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    wr32(in + 24, 0x0a000001);
    assert(dhcp_handle(&p, in, n, out, 400, &r) == 0);            /* 中继来的 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    in[240] = 12, in[241] = 200;
    assert(dhcp_handle(&p, in, 250, out, 400, &r) == 0);          /* 选项长度超出包 */
    n = packet(in, A, DISCOVER, 0, 0, 0, NULL);
    in[n - 1] = 53;
    assert(dhcp_handle(&p, in, n, out, 400, &r) == 0);            /* 选项只有一半 */
    /* 一个带全部选项的好包，从每个长度截断，再把每个选项长度字节改大：都不能越界 */
    n = packet(in, A, REQUEST, FIRST, SERVER, 0, "iPhone");
    uint8_t good[600];
    memcpy(good, in, n);
    for (int len = 0; len <= n; len++) dhcp_handle(&p, good, len, out, 400, &r);
    for (int at = 240; at < n; at++) {
        memcpy(in, good, n);
        in[at] = 0xff - (at & 1);
        dhcp_handle(&p, in, n, out, 400, &r);
        in[at] = 200;
        dhcp_handle(&p, in, n, out, 400, &r);
    }
    puts("dhcp: ok");
    return 0;
}
