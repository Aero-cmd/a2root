/*
 * udp-timing-probe.c - SAFE timing probe for the CVE-2026-98276 trigger.
 *
 * This program does NOT race bind() vs ioctl() and does NOT close a socket
 * while packets are in flight.  It only measures:
 *   1. sendto() time for a 65 KB UDP-Lite datagram to:
 *        - a closed port (send path + failed lookup + return)
 *        - a bound unfiltered socket
 *        - a bound socket with 158-insn LD_W_ABS filter + deferred checksum
 *   2. 4-sender barrier timing:
 *        arm wake time, fire -> all started, fire -> first packet readable
 *        (enqueue), per-sender sendto duration and start skew.
 *   3. close() time for plain bound, filtered bound, filtered unbound
 *      (unbound has no SOCK_RCU_FREE, so close runs __sk_destruct inline,
 *       like the dangerous close path).
 *   4. /proc/sys/kernel/panic_on_warn, panic_on_oops, panic (if readable).
 *
 * Usage: udp-timing-probe [rounds] [filter_insns]
 *   defaults: 200 rounds, 158 LD_W_ABS filter instructions (offset 60000).
 * Exit: 0 ok, 2 setup error.
 */
#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/futex.h>
#include <pthread.h>
#include <sched.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <netinet/in.h>
#include <arpa/inet.h>

#ifndef SO_ATTACH_FILTER
#define SO_ATTACH_FILTER 26
#endif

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

#define BPF_LD_W_ABS   0x20
#define BPF_RET_K      0x06
#define ACCEPT_K       0xffffffffu
#ifndef IPPROTO_UDPLITE
#define IPPROTO_UDPLITE 136
#endif
#define SOL_UDPLITE_OPT   136
#define UDPLITE_SEND_CSCOV 10
#define UDPLITE_RECV_CSCOV 11
#define UD_PAYLOAD_LEN   65000
#define UD_CSCOV         65000
#define UD_RECV_MIN      8
#define MAX_SENDERS      4
#define MAX_ROUNDS       1000

static int filter_insns = 158;
static int filter_ld_off = 60000;
static char ud_payload[UD_PAYLOAD_LEN];

static int send_cpus[MAX_SENDERS];
static int n_send;

static inline uint64_t now_ns(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}

static inline void cpu_relax(void)
{
#if defined(__aarch64__)
	__asm__ __volatile__("yield" ::: "memory");
#elif defined(__x86_64__)
	__asm__ __volatile__("pause" ::: "memory");
#else
	__asm__ __volatile__("" ::: "memory");
#endif
}

static int futex_wait_int(atomic_int *addr, int val)
{
	return (int)syscall(SYS_futex, (int *)addr, FUTEX_WAIT_PRIVATE, val,
			    NULL, NULL, 0);
}

static int futex_wake_int(atomic_int *addr, int n)
{
	return (int)syscall(SYS_futex, (int *)addr, FUTEX_WAKE_PRIVATE, n,
			    NULL, NULL, 0);
}

static int pin_cpu(int cpu)
{
	cpu_set_t set;
	CPU_ZERO(&set);
	CPU_SET(cpu, &set);
	return sched_setaffinity(0, sizeof(set), &set);
}

static int make_udplite_socket(void)
{
	return socket(AF_INET, SOCK_DGRAM, IPPROTO_UDPLITE);
}

static int set_udplite_opt(int fd, int optname, int val)
{
	if (setsockopt(fd, SOL_UDPLITE_OPT, optname, &val, sizeof(val)) != 0)
		return -errno;
	return 0;
}

static int bind_loopback(int fd, unsigned short *port)
{
	struct sockaddr_in sa;
	socklen_t sl = sizeof(sa);

	memset(&sa, 0, sizeof(sa));
	sa.sin_family = AF_INET;
	sa.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	sa.sin_port = 0;
	if (bind(fd, (struct sockaddr *)&sa, sizeof(sa)) < 0)
		return -1;
	memset(&sa, 0, sizeof(sa));
	if (getsockname(fd, (struct sockaddr *)&sa, &sl) < 0)
		return -1;
	*port = ntohs(sa.sin_port);
	return 0;
}

static int attach_slow_filter(int fd)
{
	struct sock_filter *prog;
	struct sock_fprog fprog;
	int i, rc;

	prog = calloc((size_t)filter_insns + 1, sizeof(*prog));
	if (!prog)
		return -ENOMEM;
	for (i = 0; i < filter_insns; i++) {
		prog[i].code = BPF_LD_W_ABS;
		prog[i].k = (uint32_t)filter_ld_off;
	}
	prog[filter_insns].code = BPF_RET_K;
	prog[filter_insns].k = ACCEPT_K;
	fprog.len = (unsigned short)(filter_insns + 1);
	fprog.filter = prog;
	rc = setsockopt(fd, SOL_SOCKET, SO_ATTACH_FILTER, &fprog, sizeof(fprog));
	if (rc != 0)
		rc = -errno;
	free(prog);
	return rc;
}

static int send_big(int fd, unsigned short port)
{
	struct sockaddr_in sa;

	memset(&sa, 0, sizeof(sa));
	sa.sin_family = AF_INET;
	sa.sin_port = htons(port);
	sa.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
	return sendto(fd, ud_payload, sizeof(ud_payload), MSG_DONTWAIT,
		      (struct sockaddr *)&sa, sizeof(sa)) ==
	       (ssize_t)sizeof(ud_payload) ? 0 : -1;
}

static int cmp_u64(const void *a, const void *b)
{
	uint64_t x = *(const uint64_t *)a, y = *(const uint64_t *)b;
	return (x > y) - (x < y);
}

static double mean_u64(const uint64_t *v, int n)
{
	double s = 0;
	int i;
	for (i = 0; i < n; i++)
		s += (double)v[i];
	return n ? s / n : 0;
}

static void stats(const char *name, uint64_t *v, int n)
{
	if (n <= 0) {
		printf("%-36s n=0\n", name);
		return;
	}
	qsort(v, (size_t)n, sizeof(*v), cmp_u64);
	printf("%-36s n=%3d min=%7.1f avg=%7.1f p50=%7.1f p90=%7.1f p99=%7.1f max=%7.1f us\n",
	       name, n,
	       v[0] / 1000.0,
	       mean_u64(v, n) / 1000.0,
	       v[n / 2] / 1000.0,
	       v[(int)(n * 0.90)] / 1000.0,
	       v[(int)(n * 0.99) < n ? (int)(n * 0.99) : n - 1] / 1000.0,
	       v[n - 1] / 1000.0);
}

/* barrier sender state */
static atomic_int p_epoch = 0;
static atomic_int p_go = 0;
static atomic_int p_armed = 0;
static atomic_int p_started = 0;
static atomic_int p_done = 0;
static atomic_int p_stop = 0;
static atomic_int p_txport = 0;
static int s_txfd[MAX_SENDERS];
static uint64_t sender_t0[MAX_SENDERS], sender_t1[MAX_SENDERS];
static int sender_ok[MAX_SENDERS];

static void *sender_worker(void *arg)
{
	int id = (int)(intptr_t)arg;
	int seen = 0;

	if (pin_cpu(send_cpus[id]) != 0)
		perror("pin sender");
	for (;;) {
		int cur, port;

		if (atomic_load_explicit(&p_stop, memory_order_relaxed))
			return NULL;
		while ((cur = atomic_load_explicit(&p_epoch,
						   memory_order_acquire)) == seen) {
			if (atomic_load_explicit(&p_stop, memory_order_relaxed))
				return NULL;
			futex_wait_int(&p_epoch, seen);
		}
		seen = cur;
		atomic_fetch_add_explicit(&p_armed, 1, memory_order_release);
		while (atomic_load_explicit(&p_go, memory_order_acquire) != seen) {
			if (atomic_load_explicit(&p_stop, memory_order_relaxed))
				return NULL;
			cpu_relax();
		}
		port = atomic_load_explicit(&p_txport, memory_order_relaxed);
		sender_t0[id] = now_ns();
		atomic_fetch_add_explicit(&p_started, 1, memory_order_release);
		sender_ok[id] = (send_big(s_txfd[id], (unsigned short)port) == 0);
		sender_t1[id] = now_ns();
		atomic_fetch_add_explicit(&p_done, 1, memory_order_release);
	}
}

static void read_sysctl(const char *path)
{
	FILE *f = fopen(path, "r");
	char b[64];

	if (!f) {
		printf("%-36s : cannot read (%s)\n", path, strerror(errno));
		return;
	}
	if (fgets(b, sizeof(b), f))
		printf("%-36s : %s", path, b);
	else
		printf("%-36s : empty\n", path);
	fclose(f);
}

static int drain(int fd)
{
	char b[64];
	int n = 0;
	while (recv(fd, b, sizeof(b), MSG_DONTWAIT) >= 0)
		n++;
	return n;
}

int main(int argc, char **argv)
{
	int rounds = 200;
	uint64_t *v_closed, *v_nofilt, *v_full, *v_arr, *v_dur, *v_off;
	uint64_t *v_arm, *v_spread, *v_cl_b, *v_cl_fb, *v_cl_fu;
	int n_closed = 0, n_nofilt = 0, n_full = 0;
	int n_arr = 0, n_dur = 0, n_off = 0;
	int n_arm = 0, n_spread = 0;
	int n_cl_b = 0, n_cl_fb = 0, n_cl_fu = 0;
	int nc, i, r;
	int ptx, rfd, tmp, port, rc;
	unsigned short p;
	pthread_t th[MAX_SENDERS];
	int thread_created = 0;

	if (argc > 1)
		rounds = atoi(argv[1]);
	if (rounds < 1)
		rounds = 1;
	if (rounds > MAX_ROUNDS)
		rounds = MAX_ROUNDS;
	if (argc > 2) {
		filter_insns = atoi(argv[2]);
		if (filter_insns < 1)
			filter_insns = 158;
	}

	setvbuf(stdout, NULL, _IONBF, 0);
	memset(ud_payload, 0x41, sizeof(ud_payload));
	printf("UDP-Lite timing probe (SAFE: no bind/ioctl race, no close under traffic)\n");
	printf("rounds=%d filter_insns=%d ld_off=%d payload=%d\n",
	       rounds, filter_insns, filter_ld_off, UD_PAYLOAD_LEN);

	read_sysctl("/proc/sys/kernel/panic_on_warn");
	read_sysctl("/proc/sys/kernel/panic_on_oops");
	read_sysctl("/proc/sys/kernel/panic");

	nc = (int)sysconf(_SC_NPROCESSORS_ONLN);
	printf("online CPUs: %d\n", nc);
	pin_cpu(0);
	n_send = 0;
	for (i = 1; i < nc && n_send < MAX_SENDERS; i++)
		send_cpus[n_send++] = i;
	if (n_send == 0) {
		send_cpus[0] = 0;
		n_send = 1;
	}
	printf("sender CPUs:");
	for (i = 0; i < n_send; i++)
		printf(" %d", send_cpus[i]);
	printf("\n");

	v_closed = calloc((size_t)rounds * 4, sizeof(uint64_t));
	v_nofilt = calloc((size_t)rounds * 4, sizeof(uint64_t));
	v_full = calloc((size_t)rounds * 4, sizeof(uint64_t));
	v_arr = calloc((size_t)rounds, sizeof(uint64_t));
	v_dur = calloc((size_t)rounds * n_send, sizeof(uint64_t));
	v_off = calloc((size_t)rounds * n_send, sizeof(uint64_t));
	v_arm = calloc((size_t)rounds, sizeof(uint64_t));
	v_spread = calloc((size_t)rounds, sizeof(uint64_t));
	v_cl_b = calloc(100, sizeof(uint64_t));
	v_cl_fb = calloc(100, sizeof(uint64_t));
	v_cl_fu = calloc(100, sizeof(uint64_t));
	if (!v_closed || !v_nofilt || !v_full || !v_arr || !v_dur ||
	    !v_off || !v_arm || !v_spread || !v_cl_b || !v_cl_fb || !v_cl_fu) {
		printf("out of memory\n");
		return 2;
	}

	ptx = make_udplite_socket();
	if (ptx < 0 || set_udplite_opt(ptx, UDPLITE_SEND_CSCOV, UD_CSCOV) != 0) {
		printf("sender UDP-Lite socket setup failed: errno=%d (%s)\n",
		       errno, strerror(errno));
		return 2;
	}

	/* 1a. sendto to a closed port (pre-lookup approximation) */
	tmp = make_udplite_socket();
	if (tmp < 0 || bind_loopback(tmp, &p) != 0) {
		printf("closed-port receiver setup failed\n");
		return 2;
	}
	port = p;
	close(tmp);
	for (i = 0; i < rounds; i++) {
		uint64_t t0 = now_ns();
		if (send_big(ptx, (unsigned short)port) == 0)
			v_closed[n_closed++] = now_ns() - t0;
	}

	/* 1b. sendto to bound unfiltered socket */
	rfd = make_udplite_socket();
	if (rfd < 0 || bind_loopback(rfd, &p) != 0 ||
	    set_udplite_opt(rfd, UDPLITE_RECV_CSCOV, UD_RECV_MIN) != 0) {
		printf("unfiltered receiver setup failed\n");
		return 2;
	}
	for (i = 0; i < rounds; i++) {
		uint64_t t0 = now_ns();
		if (send_big(ptx, p) == 0)
			v_nofilt[n_nofilt++] = now_ns() - t0;
		drain(rfd);
	}
	close(rfd);

	/* 1c. sendto to bound filtered socket (deferred checksum + LD filter) */
	rfd = make_udplite_socket();
	if (rfd < 0 || bind_loopback(rfd, &p) != 0 ||
	    set_udplite_opt(rfd, UDPLITE_RECV_CSCOV, UD_RECV_MIN) != 0) {
		printf("filtered receiver setup failed\n");
		return 2;
	}
	rc = attach_slow_filter(rfd);
	if (rc != 0) {
		printf("SO_ATTACH_FILTER failed: errno=%d (%s)\n", -rc, strerror(-rc));
		return 2;
	}
	port = p;
	for (i = 0; i < rounds; i++) {
		uint64_t t0 = now_ns();
		if (send_big(ptx, (unsigned short)port) == 0)
			v_full[n_full++] = now_ns() - t0;
		drain(rfd);
	}
	printf("sequential probes done: closed=%d nofilter=%d full=%d\n",
	       n_closed, n_nofilt, n_full);

	/* 2. barrier 4-sender rounds against filtered receiver */
	for (i = 0; i < n_send; i++) {
		s_txfd[i] = make_udplite_socket();
		if (s_txfd[i] < 0 ||
		    set_udplite_opt(s_txfd[i], UDPLITE_SEND_CSCOV, UD_CSCOV) != 0) {
			printf("barrier sender socket %d failed\n", i);
			return 2;
		}
	}
	for (i = 0; i < n_send; i++) {
		if (pthread_create(&th[i], NULL, sender_worker,
				   (void *)(intptr_t)i) != 0) {
			printf("pthread_create failed\n");
			return 2;
		}
		thread_created++;
	}
	usleep(20000);

	for (r = 0; r < rounds; r++) {
		int a0 = atomic_load(&p_armed);
		int s0 = atomic_load(&p_started);
		int d0 = atomic_load(&p_done);
		int e = atomic_load(&p_epoch) + 1;
		uint64_t t_arm, t_armed, t_fire, t_allstart, t_arr, t_done, lim;
		char b[64];
		ssize_t rr;

		atomic_store_explicit(&p_txport, port, memory_order_relaxed);
		t_arm = now_ns();
		atomic_store_explicit(&p_epoch, e, memory_order_release);
		futex_wake_int(&p_epoch, MAX_SENDERS);
		lim = now_ns() + 50000000ull;
		while (atomic_load_explicit(&p_armed, memory_order_acquire) - a0 < n_send &&
		       now_ns() < lim)
			cpu_relax();
		t_armed = now_ns();
		if (atomic_load_explicit(&p_armed, memory_order_acquire) - a0 < n_send) {
			printf("round %d: senders not armed\n", r);
			break;
		}
		v_arm[n_arm++] = t_armed - t_arm;

		t_fire = now_ns();
		atomic_store_explicit(&p_go, e, memory_order_release);
		lim = now_ns() + 5000000ull;
		while (atomic_load_explicit(&p_started, memory_order_acquire) - s0 < n_send &&
		       now_ns() < lim)
			cpu_relax();
		t_allstart = now_ns();
		v_spread[n_spread++] = t_allstart - t_fire;

		/* first packet readable = approximate enqueue time */
		lim = now_ns() + 10000000ull;
		for (;;) {
			rr = recv(rfd, b, sizeof(b), MSG_DONTWAIT);
			if (rr >= 0)
				break;
			if (errno != EAGAIN && errno != EWOULDBLOCK)
				break;
			if (now_ns() >= lim)
				break;
			cpu_relax();
		}
		t_arr = now_ns();
		if (rr >= 0)
			v_arr[n_arr++] = t_arr - t_fire;

		lim = now_ns() + 10000000ull;
		while (atomic_load_explicit(&p_done, memory_order_acquire) - d0 < n_send &&
		       now_ns() < lim)
			cpu_relax();
		t_done = now_ns();
		(void)t_done;

		/* wait acquire so sender arrays are visible */
		for (i = 0; i < n_send; i++) {
			uint64_t off;
			if (!sender_ok[i])
				continue;
			v_dur[n_dur++] = sender_t1[i] - sender_t0[i];
			off = sender_t0[i] >= t_fire ? sender_t0[i] - t_fire : 0;
			v_off[n_off++] = off;
		}
		drain(rfd);
	}
	close(rfd);
	atomic_store(&p_stop, 1);
	atomic_store(&p_epoch, atomic_load(&p_epoch) + 1);
	futex_wake_int(&p_epoch, MAX_SENDERS);
	for (i = 0; i < thread_created; i++)
		pthread_join(th[i], NULL);
	for (i = 0; i < n_send; i++)
		close(s_txfd[i]);

	/* 3. close() timing */
	for (i = 0; i < rounds && i < 100; i++) {
		uint64_t t0;
		int fd = make_udplite_socket(), fd2, fd3;
		if (fd < 0)
			break;
		if (bind_loopback(fd, &p) != 0) {
			close(fd);
			break;
		}
		t0 = now_ns();
		close(fd);
		v_cl_b[n_cl_b++] = now_ns() - t0;

		fd2 = make_udplite_socket();
		if (fd2 >= 0 && bind_loopback(fd2, &p) == 0 &&
		    set_udplite_opt(fd2, UDPLITE_RECV_CSCOV, UD_RECV_MIN) == 0 &&
		    attach_slow_filter(fd2) == 0) {
			t0 = now_ns();
			close(fd2);
			v_cl_fb[n_cl_fb++] = now_ns() - t0;
		} else if (fd2 >= 0) {
			close(fd2);
		}

		fd3 = make_udplite_socket();
		if (fd3 >= 0 &&
		    set_udplite_opt(fd3, UDPLITE_RECV_CSCOV, UD_RECV_MIN) == 0 &&
		    attach_slow_filter(fd3) == 0) {
			t0 = now_ns();
			close(fd3);
			v_cl_fu[n_cl_fu++] = now_ns() - t0;
		} else if (fd3 >= 0) {
			close(fd3);
		}
	}

	close(ptx);

	printf("\n=== sequential sendto 65 KB UDP-Lite ===\n");
	stats("sendto closed port", v_closed, n_closed);
	stats("sendto bound no filter", v_nofilt, n_nofilt);
	stats("sendto bound filter+checksum", v_full, n_full);
	printf("mean(full) - mean(closed)          = %.1f us (approx post-lookup work)\n",
	       (mean_u64(v_full, n_full) - mean_u64(v_closed, n_closed)) / 1000.0);
	printf("mean(full) - mean(nofilter)        = %.1f us (filter extra)\n",
	       (mean_u64(v_full, n_full) - mean_u64(v_nofilt, n_nofilt)) / 1000.0);

	printf("\n=== 4-sender barrier (fire -> packet readable, send to filtered rcv) ===\n");
	stats("arm wake (arm->all armed)", v_arm, n_arm);
	stats("fire -> all senders started", v_spread, n_spread);
	stats("fire -> first packet readable", v_arr, n_arr);
	stats("sender sendto duration", v_dur, n_dur);
	stats("sender start offset from fire", v_off, n_off);

	printf("\n=== close() timing ===\n");
	stats("close plain bound", v_cl_b, n_cl_b);
	stats("close filtered bound (RCU free)", v_cl_fb, n_cl_fb);
	stats("close filtered unbound (inline)", v_cl_fu, n_cl_fu);

	printf("\nDone. Safe probe finished normally.\n");
	return 0;
}
