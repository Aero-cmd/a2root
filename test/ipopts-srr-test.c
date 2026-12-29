/*
 * ipopts-srr-test.c - check for the missing CAP_NET_RAW check on IP source
 * route options (IPOPT_LSRR / IPOPT_SSRR).
 *
 * Fix: ff21360ed0f8 (CIP), d3915a1f5a4b (upstream),
 *      "ipv4: restrict IPOPT_SSRR and IPOPT_LSRR options".
 *
 * Target: Meta Quest 2 build 52371960030000150,
 *         kernel 4.19.325-cip132-st16-g54e66a0d196d.
 *
 * Background
 *   In build 300, setsockopt(IP_OPTIONS) copies a user option list and
 *   ip_options_get_finish() only checks that the list parses
 *   (ip_options_compile() with skb == NULL).  It does not check whether
 *   the caller has CAP_NET_RAW.  So a uid 2000 process can set a loose
 *   source route (LSRR, 131) or strict source route (SSRR, 137) on an
 *   IPv4 socket.
 *
 *   The fixed kernel (cip137 / 5.10.271 and later) adds this check in
 *   ip_options_get_finish():
 *
 *       if (opt->opt.srr && !ns_capable(net->user_ns, CAP_NET_RAW))
 *               return -EPERM;
 *
 *   So:
 *     build 300, uid 2000   -> setsockopt() returns 0, option is stored
 *     fixed kernel, uid 2000 -> setsockopt() returns -1, errno = EPERM
 *
 *   This program tries several valid option lists and reports the
 *   result.  It only sets the option; it sends no packets.
 *
 * Exit status:
 *   0 = LSRR/SSRR accepted (fix is MISSING, kernel is vulnerable)
 *   1 = LSRR/SSRR refused with EPERM (fix is present)
 *   2 = environment problem or inconclusive result
 */
#define _GNU_SOURCE
#include <errno.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/socket.h>
#include <sys/utsname.h>
#include <unistd.h>
#include <netinet/in.h>

#ifndef IPPROTO_IP
#define IPPROTO_IP 0
#endif
#ifndef IP_OPTIONS
#define IP_OPTIONS 4
#endif
#ifndef IPOPT_END
#define IPOPT_END 0
#endif
#ifndef IPOPT_NOP
#define IPOPT_NOP 1
#endif
#ifndef IPOPT_LSRR
#define IPOPT_LSRR 131
#endif
#ifndef IPOPT_SSRR
#define IPOPT_SSRR 137
#endif

struct testcase {
	const char *name;	/* what is set */
	int socktype;		/* SOCK_DGRAM or SOCK_STREAM */
	int srr;		/* 1 if this list contains LSRR/SSRR */
	const unsigned char *opts;
	int optlen;
};

/* valid lists (checked against ip_options_compile() rules):
 *   type, length, pointer=4, 4-byte address ...
 *   LSRR/SSRR need length >= 7 and (length - 3) % 4 == 0
 */
static const unsigned char opt_nop_4[] = {
	IPOPT_NOP, IPOPT_NOP, IPOPT_NOP, IPOPT_END
};
static const unsigned char opt_lsrr_1[] = {
	IPOPT_LSRR, 7, 4, 127, 0, 0, 1
};
static const unsigned char opt_ssrr_1[] = {
	IPOPT_SSRR, 7, 4, 127, 0, 0, 1
};
static const unsigned char opt_lsrr_2[] = {
	IPOPT_LSRR, 11, 4, 10, 0, 0, 1, 10, 0, 0, 2
};
static const unsigned char opt_ssrr_2[] = {
	IPOPT_SSRR, 11, 4, 10, 0, 0, 1, 10, 0, 0, 2
};

static const struct testcase cases[] = {
	/* baselines: must succeed on a vulnerable and on a fixed kernel */
	{ "empty options",             SOCK_DGRAM,  0, NULL,        0 },
	{ "options NOP,NOP,NOP,END",   SOCK_DGRAM,  0, opt_nop_4,   4 },
	/* source route options: the real test */
	{ "LSRR 127.0.0.1 (1 hop)",    SOCK_DGRAM,  1, opt_lsrr_1,  7 },
	{ "SSRR 127.0.0.1 (1 hop)",    SOCK_DGRAM,  1, opt_ssrr_1,  7 },
	{ "LSRR 10.0.0.1,10.0.0.2",    SOCK_DGRAM,  1, opt_lsrr_2, 11 },
	{ "SSRR 10.0.0.1,10.0.0.2",    SOCK_DGRAM,  1, opt_ssrr_2, 11 },
	{ "LSRR 127.0.0.1 (1 hop)",    SOCK_STREAM, 1, opt_lsrr_1,  7 },
	{ "SSRR 127.0.0.1 (1 hop)",    SOCK_STREAM, 1, opt_ssrr_1,  7 },
};

enum kind {
	K_ACCEPTED = 0,
	K_EPERM,
	K_EACCES,
	K_OTHER,
	K_SOCKFAIL,
};

static const char *kind_name(int k)
{
	switch (k) {
	case K_ACCEPTED: return "ACCEPTED (setsockopt returned 0)";
	case K_EPERM:    return "refused, EPERM";
	case K_EACCES:   return "blocked, EACCES (SELinux?)";
	case K_OTHER:    return "other error";
	default:         return "socket() failed";
	}
}

static void print_hex(const unsigned char *p, int n)
{
	int i;
	for (i = 0; i < n; i++)
		printf("%s%02x", i ? " " : "", p[i]);
}

static void show_ids(void)
{
	struct utsname u;
	FILE *f;
	char line[256];
	unsigned long long capeff = 0;
	int have_eff = 0;

	if (uname(&u) == 0)
		printf("Kernel: %s %s %s\n", u.sysname, u.release, u.machine);
	else
		printf("Kernel: unknown\n");
	printf("UID: real %ld, effective %ld\n", (long)getuid(), (long)geteuid());

	f = fopen("/proc/self/status", "r");
	if (!f)
		return;
	while (fgets(line, sizeof(line), f)) {
		if (strncmp(line, "CapEff:", 7) == 0) {
			sscanf(line + 7, "%llx", &capeff);
			have_eff = 1;
			break;
		}
	}
	fclose(f);
	if (have_eff)
		printf("CapEff: 0x%llx  CAP_NET_RAW (bit 13): %s\n", capeff,
		       (capeff & (1ULL << 13)) ? "SET" : "not set");
}

/* returns a 'kind' value and prints one result line */
static int run_case(const struct testcase *tc)
{
	int fd, ret, err, gret;
	unsigned char got[40];
	socklen_t gl;
	const char *stype = (tc->socktype == SOCK_STREAM) ? "TCP" : "UDP";
	int kind;

	errno = 0;
	fd = socket(AF_INET, tc->socktype, 0);
	if (fd < 0) {
		printf("[-] %-26s (%s): socket() failed: errno %d (%s)\n",
		       tc->name, stype, errno, strerror(errno));
		return K_SOCKFAIL;
	}

	errno = 0;
	ret = setsockopt(fd, IPPROTO_IP, IP_OPTIONS, tc->opts,
			 (socklen_t)tc->optlen);
	err = errno;

	memset(got, 0, sizeof(got));
	gl = sizeof(got);
	gret = getsockopt(fd, IPPROTO_IP, IP_OPTIONS, got, &gl);
	close(fd);

	if (ret == 0) {
		kind = K_ACCEPTED;
	} else if (err == EPERM) {
		kind = K_EPERM;
	} else if (err == EACCES) {
		kind = K_EACCES;
	} else {
		kind = K_OTHER;
	}

	if (kind == K_ACCEPTED) {
		printf("[%s] %-26s (%s): setsockopt() = 0, %s\n",
		       tc->srr ? "!!" : "ok", tc->name, stype,
		       kind_name(kind));
		if (gret == 0 && gl > 0) {
			printf("     getsockopt(IP_OPTIONS) returned %d bytes: ",
			       (int)gl);
			print_hex(got, (int)gl);
			printf("\n");
		} else {
			printf("     getsockopt(IP_OPTIONS) returned %d bytes\n",
			       (gret == 0) ? (int)gl : -1);
		}
	} else {
		printf("[--] %-26s (%s): setsockopt() = -1, errno %d (%s), %s\n",
		       tc->name, stype, err, strerror(err), kind_name(kind));
	}
	return kind;
}

int main(void)
{
	const int n = (int)(sizeof(cases) / sizeof(cases[0]));
	int i;
	int baseline_fail = 0, sock_fail = 0;
	int srr_accepted = 0, srr_eperm = 0, srr_eacces = 0, srr_other = 0;
	int srr_total = 0;

	setvbuf(stdout, NULL, _IONBF, 0);
	printf("IP_OPTIONS LSRR/SSRR check (fix ff21360ed0f8)\n");
	printf("================================================\n");
	show_ids();
	printf("\n");

	for (i = 0; i < n; i++) {
		int k = run_case(&cases[i]);

		if (!cases[i].srr) {
			if (k != K_ACCEPTED)
				baseline_fail++;
			continue;
		}
		srr_total++;
		switch (k) {
		case K_ACCEPTED: srr_accepted++; break;
		case K_EPERM:    srr_eperm++;    break;
		case K_EACCES:   srr_eacces++;   break;
		case K_SOCKFAIL: sock_fail++;    break;
		default:         srr_other++;    break;
		}
	}

	printf("\n------------------------------------------------\n");

	if (sock_fail > 0) {
		printf("Result: INCONCLUSIVE - socket() failed for some tests.\n");
		printf("  Check that the process can create IPv4 sockets.\n");
		return 2;
	}

	if (baseline_fail > 0) {
		printf("Result: ENVIRONMENT PROBLEM\n");
		printf("  A baseline setsockopt(IP_OPTIONS) call failed, so this\n");
		printf("  process cannot use IP_OPTIONS here (SELinux or seccomp).\n");
		printf("  The LSRR/SSRR result cannot be trusted.\n");
		return 2;
	}

	printf("Source route tests: %d total, %d accepted, %d EPERM, %d EACCES, %d other\n",
	       srr_total, srr_accepted, srr_eperm, srr_eacces, srr_other);

	if (srr_accepted > 0) {
		printf("\n[!] VULNERABLE: setsockopt(IP_OPTIONS) accepted an\n");
		printf("    LSRR/SSRR option without CAP_NET_RAW.\n");
		printf("    Fix ff21360ed0f8 is MISSING on this kernel.\n");
		printf("    Note: this is an information leak bug, not a root bug.\n");
		return 0;
	}

	if (srr_eperm > 0 && srr_other == 0) {
		printf("\n[+] NOT VULNERABLE to this check: LSRR/SSRR was refused\n");
		printf("    with EPERM (no CAP_NET_RAW).\n");
		printf("    Fix ff21360ed0f8 is PRESENT on this kernel.\n");
		return 1;
	}

	if (srr_eacces > 0 && srr_eperm == 0) {
		printf("\nResult: BLOCKED BY SELINUX (EACCES), not a kernel verdict.\n");
		printf("  The process is not allowed to call setsockopt(IP_OPTIONS).\n");
		return 2;
	}

	printf("\nResult: INCONCLUSIVE - unexpected error(s) on the LSRR/SSRR tests.\n");
	printf("  See the errno values above.\n");
	return 2;
}
