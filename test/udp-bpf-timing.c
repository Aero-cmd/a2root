/*
 * udp-bpf-timing.c - SAFE timing probe: split UDP-Lite post-lookup work
 * into software checksum + security hook vs BPF filter runtime.
 *
 * Why: sk_filter_trim_cap() calls security_sock_rcv_skb() BEFORE running
 * the BPF filter.  After socket free, sk->sk_security is NULL (SELinux),
 * so a receiver that has not yet reached the security hook panics with a
 * NULL deref.  A receiver already inside the BPF filter survives close
 * (filter release is RCU) and enqueues into the freed object -> leak.
 * Therefore close must free the socket while the receiver is inside the
 * BPF program, not during the checksum before the security hook.
 *
 * Modes (all 65000-byte UDP-Lite, RECV_CSCOV=8, SEND_CSCOV=65000):
 *   0: no filter -> checksum skipped, no BPF
 *   1: 1-insn RET accept filter -> checksum + security hook only
 *   2: 158 LD_W_ABS k=60000 + RET -> checksum + security + BPF
 *   3: 158 LD_W_ABS k=65000 + RET -> same, later offset
 *   4: 158 LD_W_ABS k=65004 + RET -> same, last 4 bytes
 * Also measures close() of bound/unbound filtered UDP-Lite sockets.
 *
 * SAFE: no bind/ioctl race, no close while traffic is in flight.
 * Usage: udp-bpf-timing [cpu] [samples] [idle_us]
 *   defaults: CPU 1, 100 samples, idle_us 0 (back-to-back warm loop).
 *   idle_us > 0 sleeps between sends (cold per-attempt check).
 */
#define _GNU_SOURCE
#include <errno.h>
#include <pthread.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/socket.h>
#include <sys/time.h>
#include <netinet/in.h>
#include <arpa/inet.h>

#ifndef SO_ATTACH_FILTER
#define SO_ATTACH_FILTER 26
#endif
#ifndef IPPROTO_UDPLITE
#define IPPROTO_UDPLITE 136
#endif
#define SOL_UDPLITE_OPT 136
#define UDPLITE_SEND_CSCOV 10
#define UDPLITE_RECV_CSCOV 11
#define UD_PAYLOAD_LEN 65000
#define UD_CSCOV 65000
#define UD_RECV_MIN 8
#define PAY_LEN 65000
#define LD_INSNS 158

struct sock_filter {
	uint16_t code;
	uint8_t jt;
	uint8_t jf;
	uint32_t k;
};
struct sock_fprog {
	unsigned short len;
	struct sock_filter *filter;
};
#define BPF_LD_W_ABS 0x20
#define BPF_RET_K 0x06
#define ACCEPT_K 0xffffffffu

static char payload[PAY_LEN];
static int cpu_sel = 1;
static int idle_us = 0;

static int pin_cpu(int cpu)
{
	cpu_set_t set;
	CPU_ZERO(&set);
	CPU_SET(cpu, &set);
	return sched_setaffinity(0, sizeof(set), &set);
}

static uint64_t now_ns(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}

static int make_sock(void)
{
	return socket(AF_INET, SOCK_DGRAM, IPPROTO_UDPLITE);
}

static int set_opt(int fd, int opt, int val)
{
	return setsockopt(fd, SOL_UDPLITE_OPT, opt, &val, sizeof(val));
}

static int bind_lo(int fd, unsigned short *port)
{
	struct sockaddr_in sa;
	socklen_t sl = sizeof(sa);

	memset(&sa, 0, sizeof(sa));
	sa.sin_family = AF_INET;
	sa.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	if (bind(fd, (struct sockaddr *)&sa, sizeof(sa)) != 0)
		return -1;
	memset(&sa, 0, sizeof(sa));
	if (getsockname(fd, (struct sockaddr *)&sa, &sl) != 0)
		return -1;
	*port = ntohs(sa.sin_port);
	return 0;
}

static int attach_filter_mode(int fd, int mode)
{
	struct sock_filter *p;
	struct sock_fprog fp;
	int i, n, rc;

	if (mode == 0)
		return 0;
	if (mode == 1) {
		p = calloc(1, sizeof(*p));
		if (!p)
			return -ENOMEM;
		p[0].code = BPF_RET_K;
		p[0].k = ACCEPT_K;
		fp.len = 1;
		fp.filter = p;
	} else {
		uint32_t off = mode == 2 ? 60000 : (mode == 3 ? 65000 : 65004);
		n = LD_INSNS + 1;
		p = calloc((size_t)n, sizeof(*p));
		if (!p)
			return -ENOMEM;
		for (i = 0; i < LD_INSNS; i++) {
			p[i].code = BPF_LD_W_ABS;
			p[i].k = off;
		}
		p[LD_INSNS].code = BPF_RET_K;
		p[LD_INSNS].k = ACCEPT_K;
		fp.len = (unsigned short)n;
		fp.filter = p;
	}
	rc = setsockopt(fd, SOL_SOCKET, SO_ATTACH_FILTER, &fp, sizeof(fp));
	if (rc != 0)
		rc = -errno;
	free(p);
	return rc;
}

static int send_big(int fd, unsigned short port)
{
	struct sockaddr_in sa;

	memset(&sa, 0, sizeof(sa));
	sa.sin_family = AF_INET;
	sa.sin_port = htons(port);
	sa.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	return sendto(fd, payload, sizeof(payload), MSG_DONTWAIT,
		      (struct sockaddr *)&sa, sizeof(sa)) ==
	       (ssize_t)sizeof(payload) ? 0 : -1;
}

static int drain(int fd)
{
	char b[256];
	int n = 0;
	while (recv(fd, b, sizeof(b), MSG_DONTWAIT) >= 0)
		n++;
	return n;
}

static int cmp_u64(const void *a, const void *b)
{
	uint64_t x = *(const uint64_t *)a, y = *(const uint64_t *)b;
	return (x > y) - (x < y);
}

static void stats(const char *name, uint64_t *v, int n)
{
	double sum = 0;
	int i;

	if (n <= 0) {
		printf("%-34s n=0\n", name);
		return;
	}
	for (i = 0; i < n; i++)
		sum += (double)v[i];
	qsort(v, (size_t)n, sizeof(*v), cmp_u64);
	printf("%-34s n=%3d min=%5.1f p10=%5.1f p50=%5.1f p90=%5.1f avg=%5.1f max=%5.1f us\n",
	       name, n, v[0] / 1000.0, v[n / 10] / 1000.0, v[n / 2] / 1000.0,
	       v[(int)(n * 0.9)] / 1000.0, sum / n / 1000.0, v[n - 1] / 1000.0);
}

int main(int argc, char **argv)
{
	int samples = 100;
	static const char *names[5] = {
		"no filter (no csum, no BPF)",
		"1-insn RET filter (csum+sec)",
		"158 LD_W k=60000 (csum+sec+BPF)",
		"158 LD_W k=65000 (csum+sec+BPF)",
		"158 LD_W k=65004 (csum+sec+BPF)",
	};
	int ptx, mode, i, n, ncpus;
	uint64_t *vals;
	uint64_t *close_b, *close_u, *close_1;
	int nb = 0, nu = 0, n1 = 0;

	if (argc > 1)
		cpu_sel = atoi(argv[1]);
	if (argc > 2)
		samples = atoi(argv[2]);
	if (argc > 3)
		idle_us = atoi(argv[3]);
	if (idle_us < 0)
		idle_us = 0;
	if (idle_us > 100000)
		idle_us = 100000;
	if (samples < 10)
		samples = 10;
	if (samples > 1000)
		samples = 1000;

	setvbuf(stdout, NULL, _IONBF, 0);
	memset(payload, 0x41, sizeof(payload));
	ncpus = (int)sysconf(_SC_NPROCESSORS_ONLN);
	if (cpu_sel < 0 || cpu_sel >= ncpus)
		cpu_sel = 0;
	if (pin_cpu(cpu_sel) != 0)
		perror("pin");
	printf("UDP-Lite BPF timing probe (SAFE, no race, no close under traffic)\n");
	printf("CPU %d, samples %d, idle_us %d, payload %d, LD insns %d\n",
	       cpu_sel, samples, idle_us, UD_PAYLOAD_LEN, LD_INSNS);

	vals = calloc((size_t)samples, sizeof(uint64_t));
	close_b = calloc((size_t)samples, sizeof(uint64_t));
	close_u = calloc((size_t)samples, sizeof(uint64_t));
	close_1 = calloc((size_t)samples, sizeof(uint64_t));
	ptx = make_sock();
	if (!vals || !close_b || !close_u || !close_1 || ptx < 0 ||
	    set_opt(ptx, UDPLITE_SEND_CSCOV, UD_CSCOV) != 0) {
		printf("setup failed errno=%d\n", errno);
		return 2;
	}

	for (mode = 0; mode < 5; mode++) {
		int rfd = make_sock();
		unsigned short port = 0;
		int rc;
		n = 0;
		if (rfd < 0 || bind_lo(rfd, &port) != 0 ||
		    set_opt(rfd, UDPLITE_RECV_CSCOV, UD_RECV_MIN) != 0) {
			printf("receiver setup failed mode %d errno=%d\n", mode, errno);
			return 2;
		}
		rc = attach_filter_mode(rfd, mode);
		if (rc != 0) {
			printf("attach mode %d failed errno=%d (%s)\n", mode, -rc,
			       strerror(-rc));
			return 2;
		}
		/* one warmup send */
		(void)send_big(ptx, port);
		drain(rfd);
		for (i = 0; i < samples; i++) {
			uint64_t t0;
			if (idle_us > 0 && i > 0)
				usleep((useconds_t)idle_us);
			t0 = now_ns();
			if (send_big(ptx, port) == 0)
				vals[n++] = now_ns() - t0;
			while (drain(rfd) > 0)
				;
		}
		stats(names[mode], vals, n);
		close(rfd);
	}

	/* close() timing: bound vs unbound, 158-insn filter */
	for (i = 0; i < samples; i++) {
		int fd = make_sock();
		unsigned short port;
		uint64_t t0;
		if (fd < 0)
			break;
		if (bind_lo(fd, &port) == 0 &&
		    set_opt(fd, UDPLITE_RECV_CSCOV, UD_RECV_MIN) == 0 &&
		    attach_filter_mode(fd, 2) == 0) {
			t0 = now_ns();
			close(fd);
			close_b[nb++] = now_ns() - t0;
		} else {
			close(fd);
		}
	}
	for (i = 0; i < samples; i++) {
		int fd = make_sock();
		uint64_t t0;
		if (fd < 0)
			break;
		if (set_opt(fd, UDPLITE_RECV_CSCOV, UD_RECV_MIN) == 0 &&
		    attach_filter_mode(fd, 2) == 0) {
			t0 = now_ns();
			close(fd);
			close_u[nu++] = now_ns() - t0;
		} else {
			close(fd);
		}
	}
	for (i = 0; i < samples; i++) {
		int fd = make_sock();
		unsigned short port;
		uint64_t t0;
		if (fd < 0)
			break;
		if (bind_lo(fd, &port) == 0 &&
		    set_opt(fd, UDPLITE_RECV_CSCOV, UD_RECV_MIN) == 0 &&
		    attach_filter_mode(fd, 1) == 0) {
			t0 = now_ns();
			close(fd);
			close_1[n1++] = now_ns() - t0;
		} else {
			close(fd);
		}
	}

	printf("\n=== close() timing (158-insn LD filter) ===\n");
	stats("close bound filtered (RCU free)", close_b, nb);
	stats("close unbound filtered (inline)", close_u, nu);
	stats("close bound 1-insn filter", close_1, n1);
	printf("\nDone. Safe probe finished normally.\n");
	close(ptx);
	return 0;
}
