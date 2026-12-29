#define _GNU_SOURCE
#include <arpa/inet.h>
#include <errno.h>
#include <fcntl.h>
#include <linux/if_packet.h>
#include <linux/if_ether.h>
#include <netinet/in.h>
#include <sched.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/mman.h>
#include <sys/socket.h>
#include <sys/syscall.h>
#include <unistd.h>

#ifndef __NR_io_uring_setup
#define __NR_io_uring_setup 425
#endif
#ifndef __NR_perf_event_open
#define __NR_perf_event_open 241
#endif

static void try_open(const char *path)
{
	int fd = open(path, O_RDONLY);
	char b[160];
	ssize_t n;

	if (fd < 0) {
		printf("%-38s open errno=%d (%s)\n", path, errno, strerror(errno));
		return;
	}
	n = read(fd, b, sizeof(b) - 1);
	if (n < 0) {
		printf("%-38s read errno=%d (%s)\n", path, errno, strerror(errno));
	} else {
		b[n] = 0;
		for (ssize_t i = 0; i < n; i++)
			if (b[i] == '\n')
				b[i] = ' ';
		printf("%-38s read %zd: %s\n", path, n, b);
	}
	close(fd);
}

int main(void)
{
	void *p;
	uint64_t ent = 0;
	int fd;
	ssize_t n;
	char base[64];
	unsigned long req = 8;
	char params[256];

	setvbuf(stdout, NULL, _IONBF, 0);
	printf("safe leak/capability probe\n");
	try_open("/proc/self/pagemap");
	try_open("/proc/sys/kernel/perf_event_paranoid");
	try_open("/proc/sys/kernel/kptr_restrict");
	try_open("/proc/net/udp");
	try_open("/dev/kmsg");
	try_open("/proc/1/root/proc/kallsyms");

	p = mmap(NULL, 4096, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS,
		 -1, 0);
	if (p == MAP_FAILED) {
		printf("mmap failed errno=%d\n", errno);
	} else {
		memset(p, 0x42, 4096);
		fd = open("/proc/self/pagemap", O_RDONLY);
		if (fd >= 0) {
			off_t off = ((uintptr_t)p / 4096) * 8;
			n = pread(fd, &ent, 8, off);
			printf("pagemap vaddr=%p off=%lld n=%zd entry=%016llx pfn=%llx\n",
			       p, (long long)off, n, (unsigned long long)ent,
			       (unsigned long long)(ent & ((1ULL << 55) - 1)));
			close(fd);
		} else {
			printf("pagemap open errno=%d\n", errno);
		}
	}

	errno = 0;
	fd = socket(AF_PACKET, SOCK_RAW, htons(ETH_P_ALL));
	printf("AF_PACKET SOCK_RAW: fd=%d errno=%d (%s)\n", fd, errno,
	       strerror(errno));
	if (fd >= 0)
		close(fd);

	errno = 0;
	fd = socket(AF_INET, SOCK_RAW, IPPROTO_ICMP);
	printf("AF_INET SOCK_RAW ICMP: fd=%d errno=%d (%s)\n", fd, errno,
	       strerror(errno));
	if (fd >= 0)
		close(fd);

	errno = 0;
	memset(params, 0, sizeof(params));
	n = syscall(__NR_io_uring_setup, req, params);
	printf("io_uring_setup: ret=%zd errno=%d (%s)\n", n, errno,
	       strerror(errno));
	if (n >= 0)
		close((int)n);

	errno = 0;
	fd = unshare(CLONE_NEWUSER);
	printf("unshare(CLONE_NEWUSER): ret=%d errno=%d (%s)\n", fd, errno,
	       strerror(errno));

	fd = open("/proc/self/status", O_RDONLY);
	if (fd >= 0) {
		char buf[4096];
		ssize_t r = read(fd, buf, sizeof(buf) - 1);

		if (r > 0) {
			char *s;

			buf[r] = 0;
			s = strstr(buf, "CapEff:");
			if (s)
				printf("%.*s", (int)(strchr(s, '\n') - s + 1), s);
			s = strstr(buf, "Seccomp:");
			if (s)
				printf("%.*s", (int)(strchr(s, '\n') - s + 1), s);
		}
		close(fd);
	}
	snprintf(base, sizeof(base), "probe done\n");
	printf("%s", base);
	return 0;
}
