/*
 * env-probe.c - read-only probe of the runtime environment for the
 * Quest 2 build 300 kernel exploit work.
 *
 * Target: Meta Quest 2 build 52371960030000150,
 *         kernel 4.19.325-cip132-st16-g54e66a0d196d, uid 2000 (shell).
 *
 * It checks, from uid 2000:
 *   - SELinux context (/proc/self/attr/current) and enforce state
 *   - /proc/kallsyms: readable? are kernel addresses visible or zeroed?
 *   - /proc/modules: readable? addresses visible?
 *   - /proc/config.gz: readable? (runtime kernel config)
 *   - /sys/kernel/slab/UDP: readable? object_size, objs_per_slab, order, ...
 *   - /sys/fs/pstore: readable crash logs from pstore/ramoops?
 *   - /dev/kmsg open
 *   - bpf(BPF_MAP_CREATE) syscall
 *   - unshare(CLONE_NEWUSER) syscall
 *   - socket(AF_PACKET, SOCK_RAW) syscall
 *
 * Nothing here changes kernel state.  Exit status is always 0.
 */
#define _GNU_SOURCE
#include <arpa/inet.h>
#include <dirent.h>
#include <errno.h>
#include <fcntl.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/utsname.h>
#include <unistd.h>

#ifndef CLONE_NEWUSER
#define CLONE_NEWUSER 0x10000000
#endif
#ifndef __NR_bpf
#define __NR_bpf 280
#endif
#ifndef AF_PACKET
#define AF_PACKET 17
#endif

static void trim(char *s)
{
	size_t n = strlen(s);
	while (n > 0 && (s[n - 1] == '\n' || s[n - 1] == '\r'))
		s[--n] = 0;
}

/* print whole file (or the last tail_len bytes if tail_len > 0) */
static void show_file(const char *tag, const char *path, size_t tail_len)
{
	int fd;
	ssize_t n;
	char *buf;
	size_t cap = 65536;

	fd = open(path, O_RDONLY);
	if (fd < 0) {
		printf("%-28s open failed: errno %d (%s)\n", tag, errno,
		       strerror(errno));
		return;
	}
	buf = malloc(cap + 1);
	if (!buf) {
		close(fd);
		printf("%-28s out of memory\n", tag);
		return;
	}
	n = read(fd, buf, cap);
	if (n < 0) {
		printf("%-28s read failed: errno %d (%s)\n", tag, errno,
		       strerror(errno));
		free(buf);
		close(fd);
		return;
	}
	buf[n] = 0;
	close(fd);
	if (tail_len > 0 && (size_t)n > tail_len) {
		size_t skip = (size_t)n - tail_len;
		printf("%-28s OK (last %zu of %zd bytes):\n%s\n", tag, tail_len,
		       n, buf + skip);
	} else {
		trim(buf);
		printf("%-28s OK: %s\n", tag, buf);
	}
	free(buf);
}

static void check_kallsyms(void)
{
	FILE *f;
	char line[512];
	int lines = 0, nonzero = 0;

	f = fopen("/proc/kallsyms", "r");
	if (!f) {
		printf("[kallsyms] open failed: errno %d (%s)\n", errno,
		       strerror(errno));
		return;
	}
	while (fgets(line, sizeof(line), f)) {
		lines++;
		if (lines <= 3) {
			trim(line);
			printf("[kallsyms] line %d: %s\n", lines, line);
		}
		if (!nonzero && strncmp(line, "0000000000000000", 16) != 0) {
			nonzero = 1;
			trim(line);
			printf("[kallsyms] FIRST NONZERO ADDRESS: %s\n", line);
		}
	}
	fclose(f);
	printf("[kallsyms] %d lines; kernel addresses %s\n", lines,
	       nonzero ? "VISIBLE (KASLR is defeated!)" : "ZEROED (hidden)");
}

static void check_modules(void)
{
	FILE *f;
	char line[512];

	f = fopen("/proc/modules", "r");
	if (!f) {
		printf("[modules]  open failed: errno %d (%s)\n", errno,
		       strerror(errno));
		return;
	}
	if (fgets(line, sizeof(line), f)) {
		trim(line);
		printf("[modules]  first line: %s\n", line);
		if (strstr(line, "0x0000000000000000") != NULL ||
		    line[0] == '0')
			printf("[modules]  addresses look zeroed\n");
		else
			printf("[modules]  line above: check if address is real (KASLR!)\n");
	} else {
		printf("[modules]  no modules listed\n");
	}
	fclose(f);
}

static void check_slab(void)
{
	DIR *d;
	struct dirent *de;
	int total = 0, have_udp = 0, shown = 0;
	static const char *attrs[] = {
		"object_size", "objs_per_slab", "order", "objects",
		"slabs", "cpu_partial", "aliases", NULL
	};
	int i;

	d = opendir("/sys/kernel/slab");
	if (!d) {
		printf("[slab]     /sys/kernel/slab: errno %d (%s)\n", errno,
		       strerror(errno));
		return;
	}
	while ((de = readdir(d)) != NULL) {
		if (de->d_name[0] == '.')
			continue;
		total++;
		if (strcmp(de->d_name, "UDP") == 0)
			have_udp = 1;
		if (shown < 6) {
			printf("[slab]     entry: %s\n", de->d_name);
			shown++;
		}
	}
	closedir(d);
	printf("[slab]     %d entries, UDP cache %s\n", total,
	       have_udp ? "found" : "NOT found");

	if (!have_udp)
		return;
	for (i = 0; attrs[i]; i++) {
		char path[160], tag[64];
		snprintf(path, sizeof(path), "/sys/kernel/slab/UDP/%s", attrs[i]);
		snprintf(tag, sizeof(tag), "UDP/%s", attrs[i]);
		show_file(tag, path, 0);
	}
}

static void check_pstore(void)
{
	DIR *d;
	struct dirent *de;
	int total = 0;

	d = opendir("/sys/fs/pstore");
	if (!d) {
		printf("[pstore]   /sys/fs/pstore: errno %d (%s)\n", errno,
		       strerror(errno));
		return;
	}
	while ((de = readdir(d)) != NULL) {
		if (de->d_name[0] == '.')
			continue;
		total++;
		printf("[pstore]   entry: %s\n", de->d_name);
	}
	closedir(d);
	if (total == 0) {
		printf("[pstore]   directory is empty (no stored crash log)\n");
		return;
	}
	show_file("[pstore]   console-ramoops-0", "/sys/fs/pstore/console-ramoops-0",
		  1500);
}

struct bpf_attr_min {
	uint32_t map_type;
	uint32_t key_size;
	uint32_t value_size;
	uint32_t max_entries;
	uint32_t map_flags;
	uint32_t inner_map_fd;
	uint32_t numa_node;
	char map_name[16];
	uint32_t map_ifindex;
};

static void check_bpf(void)
{
	struct bpf_attr_min attr;
	long r;

	memset(&attr, 0, sizeof(attr));
	attr.map_type = 2;	/* BPF_MAP_TYPE_ARRAY */
	attr.key_size = 4;
	attr.value_size = 8;
	attr.max_entries = 1;
	errno = 0;
	r = syscall(__NR_bpf, 0 /* BPF_MAP_CREATE */, &attr, sizeof(attr));
	if (r >= 0) {
		printf("[bpf]      bpf(MAP_CREATE) OK, fd %ld\n", r);
		close((int)r);
	} else {
		printf("[bpf]      bpf(MAP_CREATE) failed: errno %d (%s)\n",
		       errno, strerror(errno));
	}
}

static void check_syscalls(void)
{
	long r;
	int s;

	errno = 0;
	r = syscall(SYS_unshare, CLONE_NEWUSER);
	if (r == 0)
		printf("[userns]   unshare(CLONE_NEWUSER) OK\n");
	else
		printf("[userns]   unshare(CLONE_NEWUSER) failed: errno %d (%s)\n",
		       errno, strerror(errno));

	errno = 0;
	s = socket(AF_PACKET, SOCK_RAW, htons(0x0003));
	if (s >= 0) {
		printf("[packet]   AF_PACKET SOCK_RAW OK, fd %d\n", s);
		close(s);
	} else {
		printf("[packet]   AF_PACKET SOCK_RAW failed: errno %d (%s)\n",
		       errno, strerror(errno));
	}

	errno = 0;
	s = open("/dev/kmsg", O_RDONLY | O_NONBLOCK);
	if (s >= 0) {
		printf("[kmsg]     open(/dev/kmsg) OK\n");
		close(s);
	} else {
		printf("[kmsg]     open(/dev/kmsg) failed: errno %d (%s)\n",
		       errno, strerror(errno));
	}
}

static void check_configgz(void)
{
	unsigned char b[2];
	int fd = open("/proc/config.gz", O_RDONLY);

	if (fd < 0) {
		printf("[config]   /proc/config.gz open failed: errno %d (%s)\n",
		       errno, strerror(errno));
		return;
	}
	if (read(fd, b, 2) == 2 && b[0] == 0x1f && b[1] == 0x8b)
		printf("[config]   /proc/config.gz is readable (gzip file)\n");
	else
		printf("[config]   /proc/config.gz opened but read failed\n");
	close(fd);
}

int main(void)
{
	struct utsname u;

	setvbuf(stdout, NULL, _IONBF, 0);
	printf("Quest 2 build 300 environment probe\n");
	printf("===================================\n");
	if (uname(&u) == 0)
		printf("Kernel: %s %s %s\n", u.sysname, u.release, u.machine);
	printf("UID: real %ld, effective %ld\n\n", (long)getuid(), (long)geteuid());

	show_file("[selinux]  attr/current", "/proc/self/attr/current", 0);
	show_file("[selinux]  enforce", "/sys/fs/selinux/enforce", 0);
	printf("\n");

	check_kallsyms();
	check_modules();
	printf("\n");
	check_slab();
	printf("\n");
	check_pstore();
	printf("\n");
	check_configgz();
	check_bpf();
	check_syscalls();

	printf("\nDone.\n");
	return 0;
}
