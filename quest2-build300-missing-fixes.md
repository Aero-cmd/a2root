# Quest 2 build 300: missing 4.19 stable fixes that uid 2000 can reach

Checked on 27 December 2026.

## What I compared

- **Headset kernel:** build `52371960030000150`,
  `4.19.325-cip132-st16-g54e66a0d196d`.
  Source: `facebookincubator/oculus-linux-kernel`, branch
  `oculus-quest2-kernel-master`, commit `c35c802de4` ("build 5237196.3000.150").
  That tree is CIP `v4.19.325-cip132` plus Meta patches.
- **Newer upstream 4.19:** CIP `v4.19.325-cip137` (13 Nov 2026, "up to date
  with 5.10.271"). CIP keeps the 4.19 stable branch after EOL.
- **Range compared:** `v4.19.325-cip132..v4.19.325-cip137` = 2232 commits that
  touch 1777 existing files (and add 2 new files, `fs/fs_types.c` and
  `include/linux/fs_types.h`, which are a refactor, not a fix).
- **Per file in build 300:**
  - 1498 files are identical to cip132, so **every** upstream change to them
    is missing (this includes whole subsystems such as `net/ipv4/ip_options.c`,
    `net/ipv6/ip6_fib.c`, `kernel/futex.c`, `net/ipv4/fib_trie.c`, ...).
  - 276 files were changed by Meta (multi-year port). Commits that touch them
    were checked hunk by hunk against build 300 (some upstream fixes are
    present, some are missing).
  - 3 files already equal cip137.
- **Reachability filter:** the exact build-300 kernel config (extracted from
  vmlinux) and the Android 12 SELinux rules for `shell` (uid 2000 =
  `netdomain`): only TCP/UDP/ICMP/raw-IP sockets; socket ioctls and
  `setsockopt` are allowed. No `CAP_NET_RAW`, no `CAP_NET_ADMIN`, no
  user namespaces, no net namespaces.
  Off in this build: `USER_NS`, `SYSVIPC`, `FANOTIFY`, `UNIX_DIAG`,
  `POSIX_MQUEUE`, `RDS`, `TIPC`, `DCCP`, `VSOCKETS`, `NFC`, `BT_RFCOMM`,
  `TRANSPARENT_HUGEPAGE`, `USERFAULTFD`, `CRYPTO_USER_API_*`.
  `IP_SCTP=y`, but SELinux gives no `sctp_socket` permission, so SCTP is not
  usable from uid 2000.

## Missing and reachable from uid 2000

Ordered by security value. "CIP" is the commit in the 4.19 tree; "upstream" is
the mainline commit id from the commit message when it is given there.

| # | Fix (CIP / upstream) | File | Bug | Why uid 2000 reaches it | Impact |
| --- | --- | --- | --- | --- | --- |
| 1 | **CVE-2026-98276** "net: lock the socket in sock_gettstamp()" (`5b379ba44e2e` / `9ed55f3dbef4`) | `net/core/sock.c`, `net/compat.c` | `sock_get_timestamp()` and `sock_get_timestampns()` call `sock_enable_timestamp()` without the socket lock. `sock_set_flag()` is a non-atomic read-modify-write of `sk_flags`. It races with `bind()` (`udp_lib_get_port()` sets `SOCK_RCU_FREE`). The lost update clears `SOCK_RCU_FREE`; `sk_destruct()` then frees the UDP socket at once while the receive path still uses it. | UDP socket + `ioctl(SIOCGSTAMPNS)` in one thread + `bind()` in another thread. All allowed. | **UDP socket use-after-free.** The dangerous bit is `SOCK_RCU_FREE`; the same race can lose `SOCK_TIMESTAMP` instead (not dangerous, and used by the test program). |
| 2 | "ipv4: restrict IPOPT_SSRR and IPOPT_LSRR options" (`ff21360ed0f8` / `d3915a1f5a4b`) | `net/ipv4/ip_options.c` | Loose/strict source-route options were only blocked for CAP_NET_RAW on some paths; the added check is missing. | `setsockopt(IP_OPTIONS)` with an LSRR/SSRR option. Allowed for uid 2000. | Info leak: an app can force a route through a node it controls and leak TCP initial sequence numbers. No memory corruption. With the fix the `setsockopt` returns `EPERM`. |
| 3 | "futex: Prevent robust futex exit race some more" (`2daf3561792a`) | `kernel/futex.c` | A killed waiter can lose the only `FUTEX_WAITERS` wakeup; other waiters sleep forever behind a free futex. | Normal `futex()` calls and thread exit/kill. | Hang (DoS) of the process. |
| 4 | "signal: clear JOBCTL_PENDING_MASK for caller in zap_other_threads()" (`c8ad7645e95d` / `90918794a4e2`) | `kernel/signal.c` | A `SIGSTOP` racing `execve()` in a multi-threaded process leaves a stale `JOBCTL_STOP_PENDING` flag on the surviving thread. | Multi-threaded process: stop signal + `execve()` in two threads. | Kernel warning (`task_participate_group_stop` WARN). dmesg splat only. |
| 5 | "tcp: Don't call skb_clone_and_charge_r() for close()d listener in tcp_v6_do_rcv()" (`60e279eefc05` / `8e759cd1f644`) | `net/ipv6/tcp_ipv6.c` | An IPv6 listener closed while a segment is already in `tcp_v6_do_rcv()` charges the skb without the socket lock. | IPv6 TCP listener on loopback, `close()` in one thread and `connect()` in another. | Warning in `inet_sock_destruct` (`sk_forward_alloc`). Splat only. |
| 6 | "fsnotify: Fix stale object mask after concurrent mark updates" (`6d81022eb57c` / `e422777fdd47`) | `fs/notify/inotify/inotify_user.c` | Two concurrent watch updates on one inode can leave the cached inode mask stale. | inotify on files you own, two threads calling `inotify_add_watch()`. | Lost `IN_MODIFY` events. Minor. |
| 7 | "posix-cpu-timers: Fix pid refcount leak in do_cpu_nanosleep() error path" (`373aceefee19` / `87bd2ad568e1`) | `kernel/time/posix-cpu-timers.c` | `clock_nanosleep(CLOCK_PROCESS_CPUTIME_ID, ...)` error path does not drop the pid reference. | `clock_nanosleep()` with a bad flag value. | Leaks a `struct pid` reference. Minor. |
| 8 | "fs/fcntl: fix SOFTIRQ-unsafe lock order in fasync signaling" (`f05301dfd7d4`) | `fs/fcntl.c` | Wrong lock order when the fasync signal runs from softirq context. | `fcntl(F_SETOWN)` + `F_SETFL` `O_ASYNC`. | lockdep splat on debug kernels only. |
| 9 | "sysfs: clamp show() return value in sysfs_kf_read()" (`e7460f5619b0` / `454257f6d124`) | `fs/sysfs/file.c` | The prealloc read path does not clamp a `show()` result larger than `PAGE_SIZE`. | Reading sysfs files. | Hardening; no in-tree caller misbehaves in 4.19. No known bug. |
| 10 | "proc: use generic setattr() for /proc/$PID/net" (`cf72c0758e18` / `18e66ae67673`) | `fs/proc/proc_net.c` | `chmod()`/`chown()` on `/proc/$PID/net` of another process of the same uid is accepted. | `chmod()` on another process's `/proc/PID/net`. | Minor permission quirk (no memory safety impact). |
| 11 | "keys: fix lost wakeup when reaping a dead key type" (`922bc7d76ebb` / `2725ab3f5ad1`) and "KEYS: Use acquire when reading state in keyring search" (`b4d7a681d347` / `c1201b37f666`) | `security/keys/gc.c`, `security/keys/keyring.c` | Lost wakeup / missing acquire ordering in keyring code. | `keyctl()` / `add_key()` (only if SELinux allows shell; check with `strace`). | Hang (minor) / theoretical ordering bug. |
| 12 | "ptrace: slightly saner 'get_dumpable()' logic" (`326b1c50eedc` / `31e62c2ebbfd`) | `kernel/ptrace.c`, `kernel/exit.c` | `ptrace_may_access()` uses `dumpable` on tasks without an `mm` (kernel threads). | `ptrace()` on kernel threads. | Only relevant to uid 0; no help for uid 2000. |

Notes on items above:

- **#1 is the best candidate** and the only one in this list that is memory
  corruption reachable by an ordinary app. Evidence that it is missing in
  build 300: `net/core/sock.c` line 2989 (`sock_get_timestamp`) and line 3006
  (`sock_get_timestampns`) call `sock_enable_timestamp(sk, SOCK_TIMESTAMP)`
  with no `lock_sock()`. cip137 wraps that call in
  `if (!sock_flag(sk, SOCK_TIMESTAMP)) { lock_sock(sk); ...; release_sock(sk); }`.
  The fix is only in cip137 (`v4.19-st21`), not in cip132..cip136.
- The public CVE record says the bug has been there since 2.6.12, the fix is
  attributed to Eric Dumazet, and reporters Jungwoo Lee and Wongi Lee showed
  the UDP `SIOCGSTAMPNS_NEW` + `bind()` race. There is no public exploit.
- Binder has two missing UAF fixes: `eeef72d8cae5` "binder: fix UAF in
  binder_thread_release()" (upstream `114a116aaa5f`) and `7559d1b93691`
  "binder: fix UAF in binder_free_transaction()" (upstream `f223d27a546c`).
  Build 300's `binder_free_transaction()` still reads `t->to_proc` without
  `t->lock` and does not pin `t->to_thread`. `/dev/binder` is world-readable
  and writable, but the bug needs two processes that send binder transactions
  to each other. From adb shell you cannot register a service or take the
  context-manager slot (servicemanager has it), so a trigger is not practical
  from uid 2000 alone. Listed here for completeness, not in the table.

## Missing, but uid 2000 cannot trigger it alone

These fixes are also missing in build 300, but the trigger needs something
that uid 2000 does not have on this build:

- `69c4a5f195a7` "ipv4: free inet_opt and ireq_opt after an RCU grace period"
  (`net/ipv4/af_inet.c`, `tcp_ipv4.c`) - TCP options UAF. Needs a
  retransmitted SYN for the same request socket (peer), or
  `net.ipv4.tcp_migrate_req` / a BPF reuseport program.
- `0d32f3abca11` "tcp: exclude old ACKs from tcp fast path" (`tcp_input.c`) -
  needs a peer that sends an ACK older than SND.UNA.
- `2d74e479e38f` "ipv6: validate extension header length before copying to
  cmsg" (`net/ipv6/datagram.c`) - needs a malformed IPv6 packet from the
  network.
- `64d30a494748` "tcp: fix potential race in tcp_v6_syn_recv_sock()"
  (`tcp_ipv6.c`, `tcp_minisocks.c`, `syncookies.c`, `tcp_fastopen.c`) -
  remote/peer side.
- `9d0ca608d805`, `4442cbd82ace` ipv6 fib6 walker/dump (`ip6_fib.c`) -
  `/proc/net/ipv6_route` is readable, but the trigger needs a concurrent route
  deletion or a new routing table (CAP_NET_ADMIN or network events).
- `167aee6803e2` "net: guard timestamp cmsgs to real error queue skbs"
  (`net/socket.c`, `net/core/skbuff.c`) - needs an AF_PACKET socket
  (CAP_NET_RAW).
- `95654e212f53` "ipv4: validate checksum_start before completing checksum" -
  bad checksum metadata enters through netfilter/nfqueue/xfrm/tun
  (CAP_NET_ADMIN).
- `e763e5b0e703` `ipv6_find_hdr()` offset - callers are netfilter,
  xt_qtaguid and Open vSwitch (need CAP_NET_ADMIN to configure).
- `9f3967a80ad6` fib_alias RCU free, `3d98ec11413a` fib rule table id,
  `682d573d94d5` fib_rules dump, `59c3b3325d4e` XPS tc,
  `623807f7ef65` `tx_queue_len`, `81c5403f1c64` undersized MTU, the
  `ip_gre`/`ip6_tunnel`/`ip6_gre`/`ip_vti`/`ip6_vti` fixes: need
  CAP_NET_ADMIN (netlink or ioctl).
- `b782e4da3e53`, `d3eff6afa457` "inet: frags" - remote fragments (loopback
  MTU is 65536, so local UDP cannot fragment); reassembly is not reachable
  from uid 2000.
- `2a83d2a50e29` `skb_checksum_setup_ipv6()` - callers are netfilter/vhost
  paths only.
- `d982d94f3a0a` raw6 ICMP error, `42753cf1a38c` raw `ihl < 5` - raw sockets
  need CAP_NET_RAW.
- `0bc3f45a013f`, `c73877f09206` BPF sock_ops, `06585934ac80` verifier
  nospec, `6bf71f95fd2f` BPF offload - need privileged BPF / cgroup attach
  (the shell has no BPF access).
- SCTP fixes (`a6798b721439` and about 30 others) - `IP_SCTP=y`, but SELinux
  does not allow `sctp_socket` for shell, so `socket(AF_INET, SOCK_STREAM,
  IPPROTO_SCTP)` fails with `EACCES`.
- Everything in netfilter, net/sched, xfrm, net/key, seg6, netlink setlink,
  `net/packet`, `net/unix/diag.c` (`UNIX_DIAG` off), `net/core/lwt_bpf.c`.
- `4e17f412172e` "workqueue: Fix NULL current_pwq deref in flush dependency
  check" - needs an OOM inside a kworker (`create_worker()` allocation).
- `a6798b721439` already listed under SCTP.
- Not relevant to arm64: `4f76f37c2724` (x86 uprobes),
  `89b189314e76` (nommu only).
- Already present in build 300 (not missing): `2e64686258fa` reuseport cBPF
  UAF, `677e324d47b9`/`7c63bf28b24b` skb_zerocopy/skb_tx_error (OVS),
  `abfd279e75f3` pskb_carve (RDS off), `e7cbc9349d1d` inotify watch count
  leak, `3ef6f9d1b969` udp tunnel GSO.
- The line check first marked `eeef72d8cae5` (binder thread release) as
  present, but reading `binder_free_transaction()` in build 300 shows the old
  code (no `t->lock`), so both binder fixes are missing.

## Test program: CVE-2026-98276

Source: `test/cve-2026-98276.c`
Prebuilt static aarch64 binary: `dist/cve-2026-98276-test` (musl, 126 KiB).

### Idea

`bind()` sets `SOCK_RCU_FREE` in `sk->sk_flags` with a non-atomic
read-modify-write. `ioctl(SIOCGSTAMPNS)` sets `SOCK_TIMESTAMP` in the same
word the same way. When the two read-modify-write sequences overlap, one bit
is lost:

- ioctl store lands last: `SOCK_RCU_FREE` lost -> use-after-free (CVE).
- `bind()` store lands last: `SOCK_TIMESTAMP` lost -> harmless, observable.

The program races `bind()` and `ioctl(SIOCGSTAMPNS)` on the same fresh UDP
socket and then checks for the harmless case: it sends a loopback packet,
receives it, waits 300 us, and calls `ioctl(SIOCGSTAMPNS)`.

- Fix present (socket lock): the flag is set, `recvmsg()` copies the packet
  arrival time into `sk->sk_stamp`, the ioctl returns a timestamp about
  300 us old.
- Fix missing (race won): `SOCK_TIMESTAMP` is gone, `recvmsg()` does not set
  `sk_stamp`, the ioctl falls back to `ktime_get_real()` and returns "now"
  (0 ns old).

The program does **not** try to trigger the use-after-free.

### Build on Arch (only needed if you do not use the prebuilt binary)

```sh
sudo pacman -S aarch64-linux-gnu-gcc
aarch64-linux-gnu-gcc -O2 -static -pthread -o cve-2026-98276-test test/cve-2026-98276.c
```

### Run on the headset

1. Connect the headset by USB and check that adb works:

   ```sh
   adb devices
   ```

2. Push the binary and make it executable:

   ```sh
   adb push dist/cve-2026-98276-test /data/local/tmp/
   adb shell chmod 755 /data/local/tmp/cve-2026-98276-test
   ```

3. Run it for 20 seconds (the argument is the run time in seconds; the
   default is 20):

   ```sh
   adb shell /data/local/tmp/cve-2026-98276-test 20
   ```

### What the output means

Exit code 0 and this block means the kernel has no fix:

```
[!] RACE WON after 201 attempts (0.35 s)
    ioctl delay was 850 ns
    timestamp is -778 ns old, expected about 300000 ns
    SOCK_TIMESTAMP was lost: bind() and SIOCGSTAMPNS
    changed sk->sk_flags without the socket lock.
    Result: fix is MISSING (CVE-2026-98276).
```

Exit code 1 means the race did not happen in the run time. That is **not**
proof of a fix; run it longer (`... 60`), and keep the headset awake.

Exit code 2 means the environment check failed (for example
`SIOCGSTAMPNS` timestamping does not work). The program prints why.

### How I checked the program

- The sandbox host kernel is `7.0.0-38-generic`, built 4 Sep 2026, before
  the public fix (upstream fixed 7.2.8 / 7.3-rc4 and the 5.10/5.15/6.1/6.6/
  6.12 stable trees in October 2026). The native x86-64 build of this program
  detected the race on it in 18 to 201 attempts (under one second), and the
  shipped aarch64 binary detected it under `qemu-aarch64` too.
- The sequential sanity check (bind, then ioctl, then packet) gives a
  timestamp about 300 us old on the same host, so the check itself does not
  produce false hits without the race.
- **Run on the headset (28 Dec 2026, build 300):** exit code 0, `[!] RACE
  WON after 777 attempts (0.46 s)`, `ioctl delay was 1300 ns`, timestamp
  -2239 ns old. Sanity check was 444480 ns old. The headset did not crash,
  as expected: the test triggers the harmless lost-`SOCK_TIMESTAMP` case
  only, not the lost-`SOCK_RCU_FREE` use-after-free. **CVE-2026-98276 is
  confirmed missing on build 300.**
- I could not run it against a kernel that has the fix, so the "no race
  seen" output of a fixed kernel is not tested.

## Free-trigger test: CVE-2026-98276

Source: `test/cve-2026-98276-trigger.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-trigger` (NDK r27c,
API 29, dynamic PIE).

This program tries to trigger the use-after-free, not just the safe half
of the race. Each attempt: create a UDP socket; race `bind()` against
`ioctl(SIOCGSTAMPNS)` (same sweep as the first test) so the `ioctl` store
can land last and clear `SOCK_RCU_FREE`; flood loopback UDP packets to the
bound port from a pinned sender thread; after a swept delay (0..30 us,
step 100 ns) call `close(fd)` on another pinned CPU while packets arrive;
spin 2 us; next attempt creates a new socket at once (usually reuses the
just-freed slab slot).

- The program cannot see which half of the race it got. No self-check.
- A reboot, hang or adb drop during the run means the trigger probably
  fired. A normal finish means no crash was seen, not proof of safety.
- Progress line is printed and flushed every 100 attempts, just before
  `close()`, so the last line shows roughly where it stopped.
- Usage: `cve-2026-98276-trigger [seconds]` (default 30). Exit 0 = ran to
  the end, 2 = environment error.

Status: builds clean with gcc (x86-64) and NDK clang (aarch64). I did NOT
run it in the sandbox: the host kernel is vulnerable to the same bug, so a
run there could crash the VM.

**Run on the headset (28 Dec 2026, build 300):** 185375 attempts in 30.00 s,
3104430 packets sent, no crash, exit 0. About 6.2k attempts/s and about 17
packets per attempt. At the safe-half rate from the first test (about 1 in
800 attempts) roughly 100 or more dangerous-half wins should have happened.
No crash is consistent with a silent use-after-free: the freed object still
holds valid pointers, the softirq finishes before anything overwrites it,
and the next `socket()` comes 2 us later. Not proof that the race failed.

## Safe close-timing detector: CVE-2026-98276

Source: `test/cve-2026-98276-close-timing.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-close-timing`.

Idea: give the socket a receive queue (send `fill_packets` small loopback
datagrams, default 200), wait 200 us so the softirq drains (nothing in
flight at close), then time `close()`.

- `SOCK_RCU_FREE` set (no overlap, or safe half): `sk_destruct()` uses
  `call_rcu()`; the queue is purged later by the RCU callback; `close()` is
  fast.
- `SOCK_RCU_FREE` cleared (dangerous half): `sk_destruct()` runs
  `__sk_destruct()` inline; `udp_destruct_sock()` purges the whole receive
  queue inside `close()`; `close()` is slower.

The race overlap only happens at the `wait_ns` values where the two flag
updates line up, so the signal is a **cluster** of slow closes at one or two
`wait_ns` delays. Scheduling noise gives slow closes spread over all delays
and also shows up in the control closes (one control socket every 20
attempts, bind only, same fill and close timing).

The program prints every close >= 30 us immediately, and at the end prints
the close-time histogram, the 16 slowest closes, the top delays ranked by
slow-close count (>= 15 us, with >= 30 us in brackets) and a verdict with
the estimated win rate.

Usage: `cve-2026-98276-close-timing [seconds] [fill_packets]` (defaults
30 s, 200 packets). Exit 0 = ran to the end.

Check on the sandbox host (kernel `7.0.0-38-generic`, 4 vCPUs): built clean
with gcc and NDK clang; ran for 10-25 s. The host is a noisy shared VM:
control closes and race closes had the same slow rate (about 2% >= 15 us)
and slow closes were spread over all delays (top delay 22 slow, other
delays averaged 15). The verdict correctly said scheduling noise. No clear
dangerous-half cluster was seen on the host. That host kernel is 7.0, not
the 4.19 Meta kernel, so the 4.19 inline-purge signal is not proven by this
run; it follows from the build-300 source (`sk_destruct`, `udp_destruct_sock`).
Not run on the headset.

**Run on the headset (28 Dec 2026, build 300):** 8362 attempts in 60 s,
fill 200. The fast/slow contrast did not appear: control closes were ALL
slow (n=418, min 33802 ns, avg 105275 ns, max 1651459 ns, all >= 15 us) and
race closes were 20-160 us almost always (histogram 20-40us: 19, 40-80us:
2173, 80-160us: 5563, 160-320us: 431, ...). Top delays were flat (43/43 at
every delay) so the verdict said "no clear cluster" - the threshold was
saturated. This run cannot tell whether the dangerous half is won.

Source and `vmlinux.elf` disassembly confirm `sk_destruct()` tests bit 24
(`SOCK_RCU_FREE`) and calls `call_rcu()` when it is set, and
`udp_destroy_sock()` does not purge the queue. So a control close with the
flag set should be fast; it is not (~100 us with 200 queued packets). The
reason is not known yet (likely queue work running in close anyway, or a
fixed close cost). A calibration block was added to the program: at start
it times 20 normal closes each with fill 0, 1, 10 and the requested fill,
and prints min/avg/max. If fill=0 is fast and fill=200 is slow, close() is
purging the queue even without the race on build 300.

**Calibration on the headset (28 Dec 2026):** close() is slow even with an
empty queue: fill=0 min 43698 ns, avg 108237 ns; fill=1 avg 74809 ns;
fill=10 avg 81338 ns; fill=200 min 80937 ns, avg 117468 ns. So the close
time is dominated by a fixed cost (probably deferred RCU callbacks from
earlier sockets running in softirq inside the next close), not by the
current socket's queue purge. The close-timing detector cannot separate the
dangerous half on this device.

## Close + reclaim trigger: CVE-2026-98276

Source: `test/cve-2026-98276-reclaim.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim`.

WARNING: destructive test. A kernel oops, hang or headset reboot is a
possible result. Do not run it on the sandbox host (host kernel is also
vulnerable); host use was compile check only (`gcc -O2 -Wall -Wextra` clean,
NDK build clean).

Per attempt:

1. Race `bind()` vs `ioctl(SIOCGSTAMPNS)` (same two-worker race, swept
   `wait_ns` 0..sweep_max, step 50 ns).
2. Four sender threads (one per free CPU, pinned) flood loopback datagrams
   to the bound port.
3. After a swept `close_delay_ns` (0..20000 ns, step 100 ns, cycled with
   the race sweep), call `close(fd)` while packets arrive. `close()`
   unhashes the socket, then `sk_destruct()`: if `SOCK_RCU_FREE` was lost,
   `__sk_destruct()` runs inline and `sk_prot_free()` puts the
   `struct udp_sock` back into the UDP slab cache inside `close()`.
4. Immediately call `socket(AF_INET, SOCK_DGRAM)` four times on the same
   CPU. SLUB frees to the per-CPU freelist head and allocates from the
   head (LIFO), so the first new socket takes the just-freed slot.
5. Check the four new unbound sockets with `recvfrom(MSG_DONTWAIT)` and
   `getsockname()` right away and again after a 30 us spin:
   - `recvfrom() >= 0` -> `[!! STRAY PACKET]`: a receiver that looked the
     old socket up before unhash and had no reference queued its packet
     (`__udp_enqueue_schedule_skb`) into the reused `struct udp_sock`.
     That is a UAF write into the new socket and cannot happen by normal
     delivery because the new sockets are not in the UDP hash table.
   - `getsockname()` not `0.0.0.0:0` or bad errno -> `[ANOMALY]`.
   - Otherwise EAGAIN + `0.0.0.0:0` = normal.

If a receiver touches the freed object between free and reclaim, its
writes are wiped when `socket()` zeroes the object (`__GFP_ZERO` ->
`sk_prot_clear_nulls`). If it touches the object while `socket()` is still
initializing it, queue/list fields can be corrupted and the kernel can
oops. A stop at the `[attempt N] ... closing (risky step)` line pinpoints
the attempt.

Output: `[progress]` lines every 500 attempts, immediate `[!! STRAY
PACKET]`/`[ANOMALY]` lines, final summary with stray-packet counts
(immediate vs after hold), top `wait_ns` and `close_delay_ns` values by
hits, and a verdict. Clean finish = no hit seen in that run (not proof of
safety).

Usage: `cve-2026-98276-reclaim [seconds]` (default 30).

## Safe UDP-mem detector: CVE-2026-98276

Source: `test/cve-2026-98276-sockstat.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-sockstat`.

Signal: queued UDP packets charge `udp_prot.memory_allocated`, printed as
`UDP: inuse N mem M` (pages) in `/proc/net/sockstat` (readable from shell on
the headset: baseline `inuse 4 mem 4`).

Per attempt: race bind/ioctl; read mem (m0); fill the receive queue with a
rotating fill count (60, 84, ..., 204 packets); `sched_yield()`; read mem
(m1); `close()`; read mem (m2). `charge = m1 - m0`, `drop = m1 - m2`.

- `SOCK_RCU_FREE` set: `sk_destruct()` uses `call_rcu()`, so
  `udp_destruct_sock()` and the rmem release run after a grace period ->
  `drop ~ 0` (normal).
- `SOCK_RCU_FREE` lost (dangerous half): `udp_destruct_sock()` runs inside
  `close()` -> `drop ~ charge` (hit).

The rotating fill makes the previous socket's charge differ from the
current one, so deferred callbacks of earlier sockets that fire during a
try show up as `noise`, not as hits. A control socket (bind only) is
measured every 25 attempts. The program also runs a sanity check at start:
normal socket, fill=132, mem before / after fill / right after close /
after 200 ms. `+N` after fill and a drop only after 200 ms confirms the
model on the device.

Safety: this thread sends the packets itself; loopback receive processing
finishes inside `sendto`; `sched_yield()` runs before `close()`. No sender
runs during `close()`, so the detector does not trigger the UAF.

Usage: `cve-2026-98276-sockstat [seconds]` (default 30).

Sandbox check (kernel `7.0.0-38-generic`, 4 vCPUs): builds clean with gcc
and NDK clang; 12 s run = 34494 attempts (2874/s), 0 danger, 852 normal,
2 other, 0 control danger. On that 7.0 host the sanity check showed +0
pages after fill (UDP mem accounting differs from 4.19, or is not raised
for tiny queues), so most host attempts were `lowcharge`. On build 300 the
4.19 source (`__udp_enqueue_schedule_skb` -> `__sk_mem_raise_allocated`)
raises `memory_allocated` in pages per fill. Not run on the headset yet.

### v1 headset result (60 s)

Sanity line: `mem before=4 after fill=29 (+25) right after close=29 (+0)
after 200 ms=4 (-25)` for fill=132. This confirms the model: charge within
fill, still charged right after a normal close, released later by the RCU
callback. Charge follows `ceil(fill * 3 / 16)` pages (truesize 768 B per
8-byte loopback datagram): 60->12, 84->16, 108->21, 132->25, 156->30,
180->34, 204->39, all matching the log.

Result: 11313 attempts (189/s), 23 `hit`s (1 in 492), 8937 normal, 122
other, 2231 lowcharge, control danger 0 of 452. bind ~17286 ns, ioctl
~7647 ns.

But the 23 hits are very likely false positives:

- Hits were spread over many wait_ns values (450, 950, 1400, 1700,
  2200, 3000, 3350, 4000, 4150, 4250, 4350, 4450, 4600, 5050, 5500,
  5600, 5800, 5950, 6150, 7100, 16550). The flag update is a non-atomic
  `__set_bit` load/store pair; a lost update needs a narrow delay band,
  not a spread across the whole sweep.
- Earlier sockets of the run release their charge from RCU callbacks at
  random times. A callback that lands between the m1 and m2 sockstat
  reads gives a positive `drop` that does not belong to this socket.
  With only 7 charge values (12..39 pages) and `+-1` page tolerance, a
  noise drop matches the current charge about 1 time in 7. Observed:
  122 mismatched noise drops + 23 matches = 145 events, and 23/145 is
  about 1/6.3. That fits pure noise.
- Control 0/452 is not decisive: at the same noise rate about 1 control
  hit was expected in 452 tries.

So the dangerous-half rate is not known yet; it may be near 1/500 (if
symmetric with the safe half) or much lower. v2 fixes the measurement.

## Safe UDP-mem detector v2 (unique charges + paired control)

Source: `test/cve-2026-98276-sockstat2.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-sockstat2`.

Changes from v1:

1. Start calibration with quiet waits: fill 24, 30, 36, ... 240 packets
   (step 6, 37 candidates) are measured one by one, one fill per
   distinct charge value (about 41 values, 5..45 pages, 1-2 pages apart).
   The schedule uses each value once in ascending charge order and
   repeats only after ~41 attempts (about 250 ms). Pending callbacks
   belong to the last few sockets, which all have a different charge.
2. Hit rule is exact: `drop == charge`, no `+-1` page slack.
3. Paired control: every race attempt is followed by a bind-only control
   socket with the SAME fill count, measured the same way. Both columns
   see the same callback noise; a real dangerous half appears only in
   the race column.
4. `/proc/net/sockstat` stays open and is read with `lseek`+`read`.

Output: calibration table, `[!! RACE HIT n]` and `[control HIT n]` lines,
progress lines, and a verdict that compares race hits with control hits
and lists race hits per wait_ns and per fill.

Host check (7.0.0-38-generic, 4 vCPUs): builds clean, 8 s run = 3562
pairs (445 pairs/s). Host UDP mem accounting does not charge tiny queues
(`charge=0`), so calibration fell back to the 7 old fills and most
samples were lowcharge; code paths, control pairing and reports ran
without error. Not run on the headset yet.

Usage: `cve-2026-98276-sockstat2 [seconds]` (default 60).

### sockstat2 headset result (60 s): dangerous half is real

7392 pairs (123 pairs/s), 7392 bound race attempts, 7392 controls.

- Race hits (drop == charge): **13** in 7392, about **1 in 569**.
- Control hits: **0** in 7392 (same fills, same measurements, no race).
- Race other/noise: 41; control other/noise: 47; lowcharge ~1260 each.
- Hits by fill: 24, 42, 48, 54, 102, 108, 138, 144, 174, 180, 210,
  216 (2 hits); spread over fills.
- Hits by wait_ns: 1800, 4750, 5100, 5300, 5600, 6900, 7300, 7400,
  7550, 7650, 7750, 8000 (1 hit each; ~20 attempts per offset).

Why this is not noise: with 41 distinct charge values and exact matching,
a noise drop matches the current charge about 1 time in 41. From the
~45 noise events per column, about 1 false hit was expected in race and
about 1 in control. 13 race hits against 0 control hits is far outside
that (Poisson P(>=13 | ~1) ~ 1e-9). The safe-half test won about 1 in 800,
so a dangerous-half rate of 1/569 is plausible and symmetric.
The spread over wait_ns (1.8-8 us) is taken as scheduler/syscall jitter:
the race is a non-atomic `__set_bit` load/store pair, and the bind flag
set happens near the end of bind() (after hash insert), so the overlap
delay has a wide, jittery range.

### reclaim v1 headset result (30 s): no hit seen

4047 attempts (135/s), 4 senders, 1,002,483 packets sent (about 248 per
attempt). 0 stray packets, 0 anomalies, 0 socket failures, no crash.
Only ~7 dangerous-half wins were expected in 4047 attempts (4047/569),
so zero strays is not surprising. Two problems in v1:

1. Window too narrow: after __udp4_lib_lookup_skb() the receiver reaches
   __udp_enqueue_schedule_skb() in only ~1-3 us; close() from unhash to
   kmem_cache_free() is similar. So the receiver normally finishes
   enqueueing before the socket is freed, even when the dangerous half
   is won.
2. Sweep coverage: with n_off=241 and close_delay step 100 ns, 4047
   attempts only reached close_delay 0..1600 ns (log shows 0, 200, ...,
   1600). The rest of the 20 us close_delay sweep was never tried.

## Slow-filter probe: CVE-2026-98276

Source: `test/cve-2026-98276-filterprobe.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-filterprobe`.

Safe probe. Attaches a classic BPF filter to a bound loopback UDP socket
and measures sendto() time, which includes the loopback receive path and
the filter run (`udp_queue_rcv_one_skb()` -> `sk_filter_trim_cap()`, after
lookup, before enqueue). Filter types: ADD, MUL, DIV, MOD, LD_B/H/W;
4095 instructions + RET accept. `BPF_JIT_ALWAYS_ON=y`, so classic filters
are converted to eBPF and JIT-compiled.

Host check (7.0.0-38-generic, x86_64, not the headset): baseline ~2 us
per sendto; ADD 4095 ~3 us; MUL 4095 ~5 us; DIV 4095 ~16 us avg
(min 12.8 us); MOD 4095 ~21 us avg (min 16.8 us); LD_B 4095 failed with
ENOMEM (program too large after conversion); LD_B 512 only ~2.6 us.
MOD 4095 is the slowest working filter on the host; arm64 UDIV should be
at least as slow.

Headset result (build 300, aarch64): `SO_ATTACH_FILTER` is allowed for uid
2000, but large filters fail with ENOMEM:

- none: 4.8/5.5 us (min/avg per sendto); MOD 2048: 14.0/18.4 us
  (about +13 us of filter time); DIV 2048: 10.0/11.1 us.
- 4095 instructions fail for ADD, MUL, DIV and MOD; LD_B 512 also fails.
- Cause: `__sk_filter_charge()` charges `bpf_prog_size(len)` (about
  56 + 8*len bytes) against `sysctl_optmem_max` (default 20480 bytes on
  Android). 4095 eBPF instructions are ~32.8 KB > 20480 -> ENOMEM.
  LD_B expands during classic->eBPF conversion, so even 512 is too big.
- Therefore the largest usable filter is about 2500 instructions
  (20480 - 64) / 8 = 2552 -> MOD ~2500 gives ~16 us of filter time.

The updated probe prints RLIMIT_MEMLOCK, optmem_max and scans MOD sizes
512..4095 (detaching each filter) to show the exact largest size that
attaches and its per-sendto cost.

## Close + reclaim trigger v2 (slow filter): CVE-2026-98276

Source: `test/cve-2026-98276-reclaim2.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim2`.

WARNING: destructive test (oops/hang/reboot possible). Do not run on the
sandbox host (host kernel is vulnerable). Host use was compile check only
(gcc and NDK builds clean).

Idea: widen the receiver's lookup-to-enqueue window so it covers close()'s
unhash-to-free time. Each attempt:

1. Race bind vs ioctl (wait_ns sweep, step 50 ns).
2. Attach a 4095-instruction MOD K=3 classic BPF filter (RET accept) to
   the raced socket. The filter runs in the receiver after lookup and
   before enqueue, for tens of us per packet.
3. Four pinned sender threads flood loopback datagrams to the port. Wait
   for the first sendto() to finish (so receivers are in their next
   filtered packet), spin close_delay (swept 0..20 us, step 100 ns), then
   close(fd) while senders are inside the filter.
4. Stop senders right after close(); on the same CPU call
   socket(AF_INET, SOCK_DGRAM) x4 to reclaim the freed struct udp_sock.
5. Check the 4 unbound sockets with recvfrom(MSG_DONTWAIT) and
   getsockname(), immediately and after a 50 us spin.

Signals: `[!! STRAY PACKET n]` = UAF write into the reclaimed socket
(success); `[ANOMALY]`; crash/reboot right after `... closing (risky
step)`. The program also prints the measured filter cost (sendto min/avg
ns for a filtered socket), progress lines, and average phase costs (race,
attach, wait, close, reclaim, check) to see where time goes.

Update after the headset filter probe (ENOMEM above):

- The program now reads optmem_max and RLIMIT_MEMLOCK, tests attach on a
  temporary socket, and if the requested size fails with ENOMEM it binary
  searches and uses the largest MOD filter that fits (likely ~2500
  instructions).
- `close_delay` is now random in 0..20000 ns (step 100 ns) on every
  attempt, because the old `attempts / n_off` cycle only reached 1.6 us
  of the range in 30 s.
- Up to 5 sender threads (one on each CPU left after main, bind, ioctl).
- Same detection: check the 4 unbound reclaimed sockets immediately and
  after 50 us.

Host use was compile check only (`gcc -O2 -Wall -Wextra` clean, NDK build
clean). Not run on the headset yet.

Usage: `cve-2026-98276-reclaim2 [seconds] [filter_insns]` (default 30 s,
requested 4095 instructions, auto-reduced to the largest that fits;
0 = no filter).

### reclaim2 headset result (60 s, 2547-insn MOD filter): 0 stray, 0 leak info yet

Headset filter probe: optmem_max=20480 -> largest MOD filter that fits is
2544 insns (2560 fails ENOMEM); MOD 2544 costs ~15-16 us per sendto
(19.7 us min, 28 us avg vs 5.3 us baseline).

reclaim2 auto-selected 2547 insns; 5 senders; random close_delay 0-20 us.
Result: 17455 attempts (291/s), 0 stray packets, 0 anomalies, 0 attach
failures, no crash. At 1 dangerous win in 569 attempts, about 31 wins
(95% range ~22-39) should have happened in that run. 0 strays with ~31
wins shows the trigger timing still misses the usable window, not that
the dangerous half is absent.

Phase timings from the run (average per attempt): race=568.9 us,
attach=1944.5 us, wait=108.0 us, close=224.1 us, reclaim=132.2 us,
check=421.3 us (total 3.4 ms). The nominal costs are ~10-30 us each.
Cause: 5 sender threads + 2 race workers spin at 100% on 7 of 8 CPUs, so
background work preempts the main thread constantly (race phase is ~40x
nominal). The filter window is only ~15-25 us, while close-tail
(unhash -> free -> close return) plus socket() reclaim is inflated to
hundreds of us. Likely order in most wins: the in-flight receiver
finishes its filter and enqueues while the old sk is still alive, or
before socket() reclaims the freed slot (object is zeroed by socket()
afterwards, so that write is silent). A pre-reclaim UAF enqueue would
leave a permanent +1 page in UDP mem and leak 1 skb, because
__udp_enqueue_schedule_skb() charges udp_memory_allocated and then
socket() zeroes sk_forward_alloc/sk_rmem_alloc on the reused object.

## Close + reclaim trigger v3 (parked senders + UDP-mem leak check)

Source: `test/cve-2026-98276-reclaim3.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim3`.

WARNING: destructive test (oops/hang/reboot possible). Do not run on the
sandbox host (host kernel is vulnerable). Host use was compile check only
(gcc and NDK builds clean).

Changes from v2:

1. Sender threads now sleep on a futex while idle (tx_active == 0) and
   are woken for each attempt. Only the 2 race workers still spin, so
   CPUs are free for background work and the main thread is not starved.
2. 2 reclaim sockets instead of 4 (less close/RCU churn per attempt).
3. UDP-mem leak check: quiet UDP mem is read before the run (3 equal
   reads 20 ms apart) and again after joining threads and closing all
   sockets. Each pre-reclaim UAF enqueue (receiver writes into freed
   socket before socket() takes the slot) adds +1 page permanently and
   leaks 1 skb; a rise of ~N pages means N such writes (system noise is
   a few pages). A stray packet on a reclaimed socket means the enqueue
   happened after socket() took the memory (the success signal).

Blocks/other settings unchanged: race bind vs ioctl, 2547-insn MOD filter
selected automatically, random close_delay 0-20 us, check unbound sockets
immediately and after 50 us.

Usage: `cve-2026-98276-reclaim3 [seconds] [filter_insns]` (default 30 s).

### reclaim3 headset result (60 s): faster, still 0 stray; leak lines needed

Headset (user paste, RESULT block only):

- 26592 attempts (all bound) in 60.10 s = 442/s (v2: 291/s); 471859 packets.
- 0 stray packets, 0 anomalies, 0 socket() failures, 0 filter failures, no crash.
- Phase averages (us): race=132.1, attach=1562.5, wait=123.4, close=120.3,
  reclaim=73.8, check=213.2 (v2: 568.9, 1944.5, 108.0, 224.1, 132.2, 421.3).
- At 1 dangerous win in 569 attempts, 26592 attempts should include about 47
  wins (same CI method: ~35-59). 0 stray packets again.
- The two leak lines (sockstat quiet baseline before run / quiet after run) were
  NOT pasted. Without them we cannot tell whether pre-reclaim UAF writes
  happened. Need: "sockstat UDP quiet baseline before run: mem N pages" and
  "sockstat UDP quiet after run: mem M pages".

Timing note: parking senders cut main-thread latency (race 4.3x, close 1.9x,
reclaim 1.8x, check 2x), but close (120 us) + first socket() (about half of
74 us) is still ~150 us, far above the ~15-20 us filter window. Filter
attach still costs 1.56 ms (JIT compile + module_alloc/vfree per attempt,
TLB shootdown IPIs, RCU callbacks), 65% of the 2.42 ms per attempt.

Why loopback packets are still valid for the bug: loopback_xmit() calls
skb_dst_force(), so skb_dst() is non-NULL at ip_rcv_finish_core() and
udp_v4_early_demux() (which would take a sk_refcnt reference and make it
safe) is skipped. Packets reach __udp4_lib_rcv() with skb->sk NULL, so the
lookup returns sk without a reference.

### reclaim3 leak lines: +2 pages (noise-level), so UAF writes are rare

Headset: quiet baseline before run = 8 pages; quiet after run = 10 pages;
delta = +2 pages. Mechanism check from source: udp_destruct_common() calls
udp_rmem_release(sk, total, 0, true), which leaves sk_forward_alloc = 0
for an empty queue; sk_prot_clear_nulls() on the next socket() zeroes
sk_forward_alloc and sk_rmem_alloc (all but the first 8 bytes sk_node.next);
so every UAF enqueue into a still-freed socket would raise
udp_memory_allocated by exactly 1 page forever (plus 1 leaked skb).

With ~47 expected dangerous wins and only +2 pages (within normal UDP mem
noise of a page or two), almost no dangerous close produced an enqueue
after free. In almost every win the in-flight receiver finished its filter
and enqueued while the old socket was still alive: the time from unhash to
kmem_cache_free (delta_post) is longer than the receiver's remaining
filter time. Likely parts of delta_post: udp_destruct_common() purging the
packets queued during the flood, RCU callbacks queued on the main CPU by
the two reclaim-socket closes of earlier attempts (they run in softirq at
the spin_unlock_bh() in udp_lib_unhash and write_unlock_bh() in
sock_orphan, right after unhash), and preemption of main. Source confirms
the close order: sk_common_release -> destroy (udp_destroy_sock: SOCK_DEAD)
-> unhash (udp_lib_unhash) -> sock_orphan -> sock_put -> __sk_free ->
sk_destruct -> inline __sk_destruct: sk_destruct()=udp_destruct_sock
(purge queue, release rmem) -> filter uncharge -> sk_prot_free (free).

## Close + reclaim trigger v4 (cleanup thread, 1 reclaim, calibration)

Source: `test/cve-2026-98276-reclaim4.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim4`.

WARNING: destructive test (oops/hang/reboot possible). Compile check only
on host (gcc + NDK build clean).

Changes from v3:

1. Cleanup thread on the spare CPU (CPU 5) closes each reclaim socket and
does one last non-blocking recvfrom() check first (catches late strays).
   Main no longer queues 2 RCU callbacks per attempt on CPU 0.
2. 1 reclaim socket instead of 2 (the freed slot is the per-CPU SLUB
   freelist head, so the first socket() gets it).
3. Main drains the receive queue with non-blocking recv() right before
   close(), so udp_destruct_common() purges almost nothing.
4. Startup calibration (idle): socket(), attach, close plain / filtered /
   filtered+4 queued / filtered+20 queued; plus min and bucket counts for
   race/close/reclaim in the run, to separate raw cost from preemption.
5. Prints bpf_jit_enable, bpf_jit_harden, unprivileged_bpf_disabled and
   probes bpf(BPF_PROG_LOAD) with a 2-insn socket filter. If allowed,
   SO_ATTACH_BPF would remove the 1.56 ms per-attempt JIT compile.
6. Leak delta printed directly: `UDP mem leak: before=N after=M delta=+K`.

Usage: `cve-2026-98276-reclaim4 [seconds] [filter_insns]` (default 30 s).
Run with a log file so nothing is lost:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim4 60" | tee ~/Downloads/reclaim4.log`

### reclaim4 headset result (60 s): leak delta +0, raw close cost too high

Headset (log `reclaim4.log`):

- 28179 attempts (469/s), 969081 packets; 0 stray (incl. cleanup thread),
  0 anomalies, leak before=3 after=3, delta = +0 pages.
  Expected dangerous wins at 1/569: about 49. Still zero UAF writes.
- bpf(BPF_PROG_LOAD) denied: errno=13 (EACCES). No SO_ATTACH_BPF.
- Calibration (idle system): socket() min 9 us avg 15 us; attach slow
  filter min 1348 us avg 1966 us; close plain empty min 43 us avg 79 us;
  close filtered empty min 69 us; close filtered 4 queued min 75 us;
  close filtered 20 queued min 68 us. Small-packet filter probe: sendto
  min 34.5 us avg 48.2 us.
- In-run (avg / min): race 99.2 / 2.9 us; attach 1494.2 us; wait 170.0 us;
  close (drain+close) 217.0 / 29.7 us; reclaim 51.6 / 16.5 us; check 73.7 us.
- close() buckets: <10 us 0, 10-20 us 0, 20-40 us 1, 40-80 us 13803,
  >=80 us 14375. reclaim() buckets: <10 us 0, 10-20 us 500,
  20-40 us 18172, >=40 us 9507.

Why still zero: raw close is 30-80 us on this device even without load
(plain close min 43 us!), and the unhash-to-free part of it is comparable
or larger than the ~30-45 us filter window. So in every dangerous win the
in-flight receiver finished its filter and enqueued while sk was still
alive. The reclaim side (socket() 16-50 us) also cannot help if the write
happens before the free.

## Close + reclaim trigger v5 (UDP-Lite deferred checksum + slow filter)

Source: `test/cve-2026-98276-reclaim5.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim5`.

WARNING: destructive test (oops/hang/reboot possible). Host use: compile
check only. A separate safe host test confirmed UDP-Lite big partial
coverage delivers (5/5) and both CSCOV setsockopts succeed.

Key idea: put a large CPU-bound step AFTER the socket lookup and BEFORE
the enqueue, in addition to the slow filter.

- Use UDP-Lite (`socket(AF_INET, SOCK_DGRAM, IPPROTO_UDPLITE=136)`) with
  partial checksum coverage. Sender sets `UDPLITE_SEND_CSCOV=65000`
  (level SOL_UDPLITE=136), payload 65000 bytes. Receiver sets
  `UDPLITE_RECV_CSCOV=8`. udplite_csum() sets skb->ip_summed=CHECKSUM_NONE;
  udplite_checksum_init() sees cscov < skb->len and sets partial_cov=1,
  cscov=65000, csum_valid=0, and udp4_csum_init() only fills skb->csum with
  the pseudo-header sum (deferred).
- Inside udp_queue_rcv_one_skb(), after the lookup, with the slow BPF
  filter attached:
  `if (rcu_access_pointer(sk->sk_filter) && udp_lib_checksum_complete(skb))`
  runs __skb_checksum_complete_head(skb, 65000) -> skb_checksum() ->
  lib/checksum.c C loop (4 bytes per iteration, no asm do_csum on arm64).
  That is a software checksum over up to 65000 bytes BEFORE the filter.
- Window = software checksum(65000) + slow filter (~30-45 us). Also the
  pre-enqueue write is now the enqueue of a ~65 KB skb (truesize ~65 KB),
  so each UAF enqueue into a still-freed socket charges about 17 pages to
  udp_memory_allocated -> leak delta jumps by ~17 pages per write (clear
  vs. noise of 1-2 pages).
- Slab note (corrected 28 Dec 2026): udplite_prot has obj_size
  sizeof(struct udp_sock), the same as udp_prot. Both call
  kmem_cache_create_usercopy() with usersize 0 and flags
  SLAB_HWCACHE_ALIGN | SLAB_ACCOUNT. With CONFIG_SLAB_MERGE_DEFAULT=y,
  find_mergeable() aliases the "UDP-Lite" cache to the "UDP" cache unless
  the boot option slab_nomerge is set. So UDP and UDP-Lite sockets share
  one slab cache. The trigger still uses UDP-Lite for both raced and
  reclaim sockets, which works in both cases. The SOCK_RCU_FREE race path
  is identical (udp_lib_get_port, sock_gettstamp); /proc/net/sockstat
  "UDP: mem" still reports the shared udp_memory_allocated counter
  (udplite_prot.memory_allocated points to it).

Startup safety checks inside the binary (before the trigger):

1. Small UDP filter probe (reference).
2. UDP-Lite big probe without filter and with the slow filter: prints min/
   avg/max sendto and delivered count; stops with exit 2 if socket/
   setsockopt/attach fails.
3. Same bpf sysctl/BPF_PROG_LOAD probe and calibration as v4, plus a
   "close udplite 2 big" calibration case.

Per attempt: race bind vs ioctl on UDP-Lite fd -> attach filter -> set
RECV_CSCOV=8 -> wake senders (big UDP-Lite datagrams) -> wait first big
sendto -> random close delay 0..20 us -> drain queue -> close() ->
UDP-Lite socket() x1 reclaim -> checks (immediate, after 50 us hold,
cleanup-thread late check). Leak delta printed directly.

Usage: `cve-2026-98276-reclaim5 [seconds] [filter_insns]` (default 30 s).
Run with a log file:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim5 60" | tee ~/Downloads/reclaim5.log`

### reclaim5 headset result (first run): CRASH at attempt ~501

Headset log `reclaim5.log` (3077 bytes, ends abruptly):

- Startup probes all passed:
  - small UDP filter probe: min 32.2 us avg 38.3 us, 50/50 delivered.
  - UDP-Lite probe (no filter, 65000 B, cscov 65000): min 82 us avg 120 us, 20/20.
  - UDP-Lite probe (slow filter + checksum): min 130 us avg 145 us, 20/20.
- Calibration: socket() min 9 avg 25 us; attach min 1029 avg 1730 us;
  close plain min 34 avg 43 us; close filtered 4 queued min 57 avg 84 us;
  close udplite 2 big min 11 avg 37 us. bind 9.4 us, ioctl 2.1 us.
- Progress at 500 attempts (t=0.98 s): stray=0, anom=0, sent=2360,
  avg us: race=98.7 attach=1413.0 wait=247.3 close=49.5 reclaim=52.1 check=74.3.
- Last line: `[attempt 501] t=0.98 s port=47169 wait_ns=2100 close_delay_ns=6000
  ... : closing (risky step)`. Nothing after. The process/adb died here.

Interpretation: the crash happened at the risky close() of attempt 501,
about 0.98 s in. Expected dangerous rate is 1/569, so hitting one near
attempt 500 is plausible (58% cumulative chance by then). Likely path: the
in-flight receiver survived the free, entered __udp_enqueue_schedule_skb()
on the freed object, and hit zeroed fields (sk->sk_prot / sk_data_ready,
cleared by sk_prot_clear_nulls at free) -> kernel oops/hang/reboot.
This is the UAF firing, but into the still-freed socket (crash), not yet
into the reclaimed socket (stray). Next: get crash trace (pstore) if
possible, then tune timing so the receiver's enqueue lands after the
socket() reclaim: shorter close delay / earlier free.

Confirmed by user after reboot: device came back after ~5 min, `adb devices`
shows it, `getprop ro.boot.bootreason` and `sys.boot.reason` both =
`kernel_panic,null`. `/sys/fs/pstore/` is root-only (Permission denied for
shell), so no stack trace. Kernel panic + auto-reboot confirms the crash
was in the kernel, consistent with the UAF enqueue into the freed socket.

## Close + reclaim trigger v6 (earlier close delay to aim for stray)

Source: `test/cve-2026-98276-reclaim6.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim6`.

Change from v5: default close delay is now random 0..3000 ns (was
0..20000 ns), optional argv[3] sets max ns (0..20000, step 100). Freeing
earlier in the receiver's post-lookup work leaves more time for the main
thread's socket() to reclaim the freed UDP-Lite slab slot before the
receiver enqueues. Crash (v5) = enqueue into freed object before reclaim;
stray packet (v6 target) = enqueue after reclaim.

Usage: `cve-2026-98276-reclaim6 [seconds] [filter_insns] [max_close_delay_ns]`
Default: 60 s, auto filter insns (max 2547), max delay 3000 ns.
Run with a log file:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim6 60" | tee ~/Downloads/reclaim6.log`

### reclaim6 headset result: kernel panic again around attempts 2001-2500

Log `reclaim6.log` (ends after attempt 2001 at t=4.28 s):

- Probes passed: small filter probe avg 42.0 us; UDP-Lite no filter
  79/117/249 us; with filter+checksum 128/147/259 us; 20/20 delivered.
- Progress at 2000 attempts: stray=0 anom=0 sent=8906; avg us race=68.4,
  attach=1630.1, wait=214.5, close=50.1, reclaim=65.1, check=83.9.
- Last line: attempt 2001, t=4.28 s, wait_ns=6000, close_delay_ns=2800,
  closing (risky step). Nothing after. Device rebooted (kernel_panic).

Interpretation: shorter close delay made the crash rarer (one in >2000
attempts vs one in ~500 for delay 0..20000), but it is still a crash, not a
stray: the receiver enqueues after the free and before main's socket()
completes init.  Two gaps remain: (1) receiver post-lookup work is only
~25-40 us; (2) in-run socket() avg is 65 us (vs 23 us idle) because other
senders still run 65 KB sendto calls on CPUs 1-4 during reclaim.

## Close + reclaim trigger v7 (slower LD_ABS filter, stop senders before close)

Source: `test/cve-2026-98276-reclaim7.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim7`.

v7 changes:

1. Slow filter is now classic `BPF_LD|BPF_W|BPF_ABS k=60000` repeated, then
   RET accept.  Classic LD_ABS converts to several eBPF insns including a
   call to bpf_skb_load_helper_32(); offset 60000 is beyond the linear head
   of the ~65 KB skb (payload is in page frags), so the helper also walks
   frags via skb_copy_bits() on every instruction.  The auto-probe finds the
   largest LD filter that fits optmem_max.  Host microbenchmark: max LD
   filter ~1.4x slower than max MOD filter.  argv[4]: 0 = old MOD K=3,
   nonzero = LD_W_ABS offset (default 60000).
2. Senders are stopped (tx_active=0) right after the close delay, before
   drain and close(), so no new 65 KB sendto competes with the main CPU
   during close()/socket().  In-flight sendto() calls still finish.
3. Filter probe uses a 65000-byte payload in LD mode (a small packet makes
   LD_ABS return negative and the converted program drops it).  Calibration
   queue-fill also uses big payloads in LD mode.

Usage: `cve-2026-98276-reclaim7 [seconds] [filter_insns] [max_close_delay_ns] [ld_offset]`
Defaults: 60 s, auto filter size (max that fits), 3000 ns max delay, ld_offset 60000.
Old MOD filter: pass 0 as argv[4].
Run with a log file:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim7 60" | tee ~/Downloads/reclaim7.log`

### reclaim7 headset result: FIRST STRAY PACKET (controlled UAF write), then panic

Log `reclaim7.log`:

- LD_W_ABS filter auto-sized to only 158 classic insns (expanded helper
  path eats optmem budget); attach min 485 avg 711 us.
- Filter probe (big payload, 50 sends, queue holds ~4): sendto min 64 us
  avg 100 us max 359 us, delivered 4/50 (queue full, not filter drop).
- UDP-Lite probe no filter: min 89 avg 147 max 264 us.  With LD filter +
  checksum: min 133 avg 301 max 2518 us (20/20 delivered).  So post-lookup
  work is now often 150-300 us, occasionally >2 ms.
- Calibration: socket() min 9 avg 18 us; close plain min 30 avg 45 us;
  close filtered 4 queued min 52 avg 76 us; close udplite 2 big min 10
  avg 18 us.
- **[!! STRAY PACKET 1] attempt=59 t=0.10 s when=immediate newfd[0]
  got 64 bytes from 127.0.0.1:52626 wait_ns=2900 close_delay_ns=2300
  sent=263 data=41*64 "AAAA..."**  (recvfrom on the new unbound
  UDP-Lite socket returned our 0x41 payload from the sender's port).
- Run continued after the stray: stray stayed 1 through attempt 3501
  (t=5.30 s), no anomalies; avg us at 3000-3500: attach ~1020,
  wait ~200, close ~43, reclaim ~50, check ~85.  Log ends after the attempt
  3501 print (delay 700 ns) -> kernel panic/reboot between attempt ~3501
  and ~4000 (no RESULT lines printed, no leak measurement).

Significance: the stale receiver behind the scenes ran
__udp_enqueue_schedule_skb() on the RECYCLED live socket after main's
socket() had initialized it: it charged rmem/forward_alloc, linked the
65000-byte skb into the new socket's receive queue, called sk_data_ready,
and userland then read the packet from an unbound socket that never got a
sender.  That is a proven controlled use-after-free write on the Quest 2
kernel, and the run survived it.  A later attempt still landed in the
freed-before-reclaim window and panicked the kernel.

## Close + reclaim trigger v8 (mem trace + post-close delay)

Source: `test/cve-2026-98276-reclaim8.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim8`.

WARNING: destructive test (oops/hang/reboot possible). Compile check only on
host (gcc and NDK build clean).

Changes from v7:

1. Each `[progress]` line prints the current UDP mem from
   `/proc/net/sockstat` and its delta from the quiet baseline, so a
   pre-reclaim UAF enqueue (permanent +17 page leak) shows up even if a
   later attempt panics the kernel (v7 printed the leak only in RESULT).
2. Optional argv[5] `post_close_ns` (default 0): spin that long after
   `close()` before the reclaim `socket()`. 0 = v7 behaviour. A receiver
   that enqueues during the gap hits the still-freed object (old queue
   pointers still valid) instead of the half-initialized socket, so the
   same race moves between leak, crash and stray.

Usage: `cve-2026-98276-reclaim8 [seconds] [filter_insns] [max_close_delay_ns] [ld_offset] [post_close_ns]`
Defaults: 60 s, auto filter size (max that fits), 3000 ns max delay,
ld_offset 60000, post_close_ns 0.
Run with a log file:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim8 60" | tee ~/Downloads/reclaim8.log`

### Slab inspection from adb shell (blocked)

On 28 Dec 2026 the shell user (uid 2000) ran the slab inspection commands:

- `adb shell cat /proc/cmdline` -> Permission denied
- `ls /sys/kernel/slab | grep -i udp` -> no output
- `cat /sys/kernel/slab/UDP/object_size aliases objects` -> Permission denied
- `cat /sys/kernel/slab/UDP-Lite/object_size aliases objects` -> Permission denied
- `head -3 /proc/slabinfo` -> No such file or directory

So the slab sysfs and cmdline are hidden from uid 2000 on build 300.
Readable alternative: `/proc/net/protocols` (mode 0444) prints each
protocol's `obj_size` and whether it has a slab. Headset output (28 Dec
2026): UDP 1152, UDP-Lite 1152, UDPv6 1344, UDPLITEv6 1344, TCP 2256,
TCPv6 2416, SCTP 1400, SCTPv6 1560, RAW 1008, RAWv6 1208, PING 1000,
PINGv6 1208, L2TP/IP 1008, L2TP/IPv6 1168, UNIX 1088, NETLINK 1088
(slab=no), PACKET 1536 (slab=no). Proto caches use HWCACHE_ALIGN (64-byte
alignment) and SLAB_ACCOUNT with usersize 0. Only UDP and UDP-Lite have the
same 1152-byte aligned object size, so they are the only two protocols in
that merged cache. No other protocol socket can take the freed slot.

### reclaim8 headset run 1 (filter disabled by argument mistake)

Command used: `reclaim8 30 0 3000 60000 500000`. In reclaim8, argv[2] = 0
disables the slow filter (default when omitted is 4095, which then shrinks
to the largest size that fits optmem_max). The log shows:

- `Slow filter: 0 instructions ... (disabled)`, `attach` avg 0.3 us.
- UDP-Lite probe with no filter: sendto min 84 avg 135 max 322 us.
- 22609 attempts in 30.11 s (751/s), all bound; 97379 packets sent.
- stray=0, anom=0 throughout. `[progress]` UDP mem moved 11..139 pages from
  transient queues but ended at the baseline 8 pages (RESULT leak +0).
- No crash; log completed. Expected: without the filter/checksum window the
  post-lookup path is only ~1-3 us, so the receiver finishes before close()
  frees the socket even when the SOCK_RCU_FREE race is won.

Correct filter invocation: `4095` makes the program shrink the filter to
the largest size that fits optmem_max (158 LD_W_ABS instructions; the
"Filter 4095 insns failed with ENOMEM ... using 158" line is normal).

### reclaim8 headset run 2 (filter enabled, post_close 500 us): crash

Command: `reclaim8 30 4095 3000 60000 500000`. Log `reclaim8b.log`:

- Slow filter 158 insns (LD_W_ABS k=60000). Filter probe sendto min 57 us,
  avg 171 us, max 2149 us. UDP-Lite probe no filter: 91/173/456 us; with
  filter+checksum: 132/315/1642 us (20/20 delivered).
- Calibration: socket() min 12 avg 30 us; attach 586/1233/4760 us; close
  plain 38/141/1278 us; close filtered 4 queued 53/91/182 us.
- Progress lines at 500/1000/1500 attempts: stray=0, anom=0, no leak line;
  UDP mem showed 131, 90, 56 pages (transient queues), baseline 8.
- Log ends right after the `[attempt 1501] ... closing (risky step)` line at
  t=3.69 s. No `[!! STRAY PACKET]`, no RESULT lines -> kernel panic/reboot
  between attempt 1501 and 2000 (same signature as v6/v7 crashes).

Why it still crashed: with the slow filter+checksum, in-flight receiver
work is 150-300 us typically but has a preemption tail over 1.6 ms (probe
max 1642 us; earlier 2518 us). A 500 us post-close wait is shorter than that
tail. A receiver that finishes after the wait lands in the fresh socket's
init window (crash in __sk_mem_raise_allocated / NULL sk_prot) or after the
cleanup thread has already closed the reclaim fd (writes into another freed
or reallocated object).

SLUB layout check from the build's own vmlinux disassembly:

- UDP/UDP-Lite cache object size 1152 (0x480), 64-byte aligned.
- SLUB with this config (no ctor/poison) stores the freelist pointer at
  offset object_size/2 = 0x240, encoded with the per-cache random and
  swab(object address) (CONFIG_SLAB_FREELIST_HARDENED).
- Compiled `struct sock` offsets: sk_flags 0x60; sk_drops 0xa8;
  sk_receive_queue next/prev/qlen/lock at 0xc8/0xd0/0xd8/0xdc;
  sk_rmem_alloc 0xe0; sk_forward_alloc 0xf8; sk_rcvbuf 0x104;
  sk_peer_pid 0x240; sk_data_ready 0x2a0; sk_destruct 0x2c0;
  udp_sock.reader_queue 0x440 (udp_init_sock disassembly).
- The UDP enqueue path writes 0xa8, 0xc8-0xdc, 0xe0, 0xf8 and reads 0x60,
  0x104, 0x2a0; it never touches 0x240. So an enqueue into a still-freed
  object does not corrupt the SLUB freelist pointer. Crashes must come from
  timing: a receiver finishing inside close()/destruct (WARN_ON in
  inet_sock_destruct, likely with panic_on_warn), or landing in the next
  socket's init window or a reused object after a too-short wait.

## Close + reclaim trigger v9 (long post-close wait, settled mem)

Source: `test/cve-2026-98276-reclaim9.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim9`
(38640 bytes, sha256 2b5bb0b3c225030cab718bee903e63e9f6a4d502663c65893dde94c6e6a55d62).
Host gcc and NDK clang builds clean, no warnings.

v9 changes from v8:

1. post_close_ns max raised from 500 us to 20 ms. With 5 ms the freed
   object stays free while every normal in-flight receiver finishes, so the
   enqueue lands in the free object and leaks +17 UDP mem pages before the
   reclaim socket() runs. Preemption outliers are far less likely.
2. Each `[progress]` line and the final quiet mem read sleep 5 ms first so
   loopback backlog and cleanup-thread closes settle. The printed mem delta
   then shows permanent leaks only.
3. Verdict reports UAF writes detected by leak (`delta >= 10` pages).

Usage: `cve-2026-98276-reclaim9 [seconds] [filter_insns] [max_close_delay_ns] [ld_offset] [post_close_ns]`
Recommended leak run:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim9 30 4095 3000 60000 5000000" | tee ~/Downloads/reclaim9.log`
Expected: about 150 attempts/s; every dangerous hit leaks ~17 pages and
`[progress] ... mem=... (+17*N)` grows; final RESULT leak delta is 17*N.

### reclaim9 headset result: panic between attempts 501 and 1000

Log `reclaim9.log` (command `reclaim9 30 4095 3000 60000 5000000`):

- Filter 158 insns. Filter probe min 60.9 us avg 81.8 us max 174.5 us;
  UDP-Lite no filter 81/141/494 us; filter+checksum 169/226/522 us.
- Calibration: socket() min 9 avg 19 us; attach 554/808/2045 us; close
  plain 43/66/174 us; close filtered 4 queued 54/66/83 us.
- Progress at attempt 500 (t=3.46 s): stray=0, anom=0, sent=1894,
  mem=30 (+22 over baseline 8), avg us: race=97.3 attach=1128.4 wait=237.6
  close=58.2 reclaim=5274.6 check=82.0.
- Log ends right after `[attempt 501] ... closing (risky step)`. No RESULT
  lines -> kernel panic/reboot between attempt 501 and 1000.

The +22 mem pages at attempt 500 look like one pre-reclaim UAF enqueue
(+17 pages) plus normal noise, so the free-object leak path likely worked
at least once. The panic is explained by the close timing: v8/v9 waited for
the first sender's sendto() to RETURN before close(). That first receiver
had already finished; the other three were near the END of their slow
checksum/filter. On a dangerous win, one could finish inside close() or
udp_destruct_common/inet_sock_destruct. The kernel likely has
panic_on_warn, so the WARN_ON in inet_sock_destruct panics.

## Close + reclaim trigger v10 (start-based close timing)

Source: `test/cve-2026-98276-reclaim10.c`
Prebuilt aarch64 Android binary: `dist/cve-2026-98276-reclaim10`
(38808 bytes, sha256 90022de5457033631bbbe8e8ded8b01c1bf35f528a92f6864ab8dd4093c3b2dd).
Host gcc and NDK clang builds clean, no warnings.

v10 changes from v9:

1. Sender threads bump a new `tx_started` counter BEFORE sendto(). Main
   wakes the senders, waits until all n_send senders have started, sets
   tx_active=0 at once (no new sends), spins close_delay_ns, then drains
   and calls close(). The in-flight receivers are now near the START of the
   slow deferred checksum + LD filter (150-300 us), so close() (~60 us)
   finishes long before they enqueue. They finish during the 5 ms
   post-close wait and write into the still-freed object -> clean +17 page
   leak. If close is too early (before lookup), the packet simply finds no
   socket; if too late (after enqueue), drain purges it. Neither crashes.
2. close_max_ns range raised to 0..500000 ns, default 100000 ns, step
   100 ns, so the sweep covers sender start -> lookup -> enqueue.

Usage: `cve-2026-98276-reclaim10 [seconds] [filter_insns] [max_close_delay_ns] [ld_offset] [post_close_ns]`
Recommended leak run:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim10 30 4095 100000 60000 5000000" | tee ~/Downloads/reclaim10.log`
Expected: about 150 attempts/s, close delay random 0..100 us. Progress
`mem` delta should step up by ~17 per UAF hit; RESULT leak delta 17*N.

### reclaim10 headset result: leak likely worked (+106 pages), panic still

Log `reclaim10.log` (command `reclaim10 30 4095 100000 60000 5000000`):

- Baseline UDP mem 4 pages (fresh reboot). Filter 158 insns.
- Probes: filter sendto 58.8/88.9/238.5 us; UDP-Lite no filter
  80/142/782 us; filter+checksum 132/182/349 us (min/avg/max).
- Calibration: socket() 12 us avg; attach 628 us avg; close plain
  36/145/1363 us; close filtered empty 51/70/110 us.
- Progress at attempt 500 (t=3.84 s): stray=0, anom=0, sent=2590,
  mem=110 (+106 pages over baseline), avg us: race=157.1 attach=1166.2
  wait=664.1 close=125.9 reclaim=5426.4 check=109.0.
- Log ends right after `[attempt 501] ... closing (risky step)` -> kernel
  panic/reboot between attempt 501 and 1000.

The +106 pages is about 6 x 17 pages. One dangerous win with about 6
in-flight packets could put several skbs into the same freed object during
the 5 ms wait, so the leak path probably worked. The panic is due to the
sender timing: the `wait` average is 664 us, which shows the futex wake of
4 idle sender threads is very slow and uneven. Early senders finish sendto
and send again while later senders have not started yet, so close() still
overlaps some receiver finishing inside destruct (WARN_ON in
inet_sock_destruct with panic_on_warn, or the destruct race).

## Safe timing probe (stop crashing; measure before next trigger)

Source: `test/udp-timing-probe.c`
Prebuilt aarch64 Android binary: `dist/udp-timing-probe`
(21832 bytes, sha256 47da8e20c06a3fe60e04d5e19275018a97adef8b1fa8811957bda8098b78c7bf).
Host gcc and NDK builds clean, no warnings. Ran on the host (safe, fixed
kernel): exit 0, all stages printed.

This probe does NOT race bind() vs ioctl() and does NOT close a socket
while traffic is in flight. It measures:

1. sequential sendto() of 65 KB UDP-Lite to a closed port, a bound
   unfiltered socket, and a bound socket with the 158-insn LD filter plus
   deferred checksum.
2. A 4-sender barrier: arm wake time, fire -> all senders started
   (tx_started), fire -> first packet readable by recv() (close to the
   enqueue time), sender sendto duration, sender start offset from fire.
3. close() time for plain bound, filtered bound (RCU free), and filtered
   unbound (inline __sk_destruct, like the dangerous close path).
4. /proc/sys/kernel/panic_on_warn, panic_on_oops, panic (readable or not).

Run on headset:
`adb push ~/Downloads/udp-timing-probe /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/udp-timing-probe`
`adb shell /data/local/tmp/udp-timing-probe 200 | tee ~/Downloads/probe.log`
These numbers will set v11: spin barrier for all senders (no futex wake
skew) and a close delay window where close starts after lookup and ends
before any receiver can enqueue.

### Probe headset result (`probe.log`, 200 rounds, exit 0, safe)

CPU info: 8 online CPUs; sender CPUs 1 2 3 4. panic_on_warn/oops/panic
sysctls are Permission denied for shell.

Sequential sendto 65 KB UDP-Lite (min / avg / p50 / p90 / p99 us):

- closed port: 138.9 / 277.3 / 183.3 / 358.4 / 3555.7 (ICMP slowdown)
- bound no filter: 79.4 / 139.8 / 98.9 / 188.8 / 964.2
- bound filter+checksum: 134.4 / 315.1 / 178.8 / 369.4 / 4384.8
- filter extra avg 175.3 us; full minus closed avg 37.8 us.

4-sender barrier to filtered receiver (min / avg / p50 / p90 / p99):

- arm wake (all 4 awake): 34.1 / 684.4 / 57.1 / 1874.8 / 18476.5 us
- fire -> all senders started: 0.5 / 155.4 / 0.9 / 158.2 / 3540.1 us
- fire -> first packet readable: 79.6 / 277.1 / 97.4 / 365.6 / 4736.6 us
- sender sendto duration: 75.9 / 203.6 / 187.0 / 272.7 / 718.1 us
- sender start offset from fire: 0.2 / 39.6 / 0.3 / 1.8 / 1576.9 us

close() timing (min / avg / p50 / p90 / p99 us):

- close plain bound: 4.9 / 11.9 / 6.8 / 10.8 / 187.8
- close filtered bound (RCU free): 7.3 / 20.4 / 12.8 / 24.5 / 569.5
- close filtered unbound (inline destruct): 9.0 / 19.9 / 16.7 / 29.5 / 76.7

Key conclusions:

1. A close() of an empty filtered socket with inline destruct has p50
   16.7 us, p90 29.5 us.  It is fast, but the p99 is 76.7 us.
2. With 4 senders, the first filtered enqueue is about 80-97 us, but the
   4 senders span a wide range (little cores vs big core CPU4 and
   preemption).  A 20-30 us close window at delay D therefore often
   overlaps one sender's enqueue for D in tens of microseconds.  This
   explains the v10 panic even though early senders are drained.
3. Using one sender on CPU1 (slow core) gives one clean window instead of
   four staggered completions.  Calibrate nofilter sendto time (lookup
   finish) and filtered sendto p10 (earliest enqueue estimate), then
   choose a fixed close delay D = min(nofilter p50, filtered p10 -
   inline_close p90 - 15 us).  D too early only means the sendto finds
   the socket unhashed and is dropped (safe).  D must never be late
   enough for close() to overlap the receiver finishing.

## reclaim11: one slow-core sender, auto fixed close delay

Source: `test/cve-2026-98276-reclaim11.c`
Prebuilt: `dist/cve-2026-98276-reclaim11` (40560 bytes, sha256
4d0bd15ff9606c3d0468cdad68e7d746b46809b138409541ec128d12e63d10d0).
Host gcc and NDK builds clean, no warnings.

Changes from v10:

1. n_send = 1: only the first unused CPU (CPU1, slow core) sends.  One
   packet per attempt, one completion time; no staggered 4-sender window.
2. Startup calibration on the sender CPU: 100 nofilter and 100
   filtered+checksum sendto samples, plus 40 inline destruct close samples
   on the main CPU.
3. Fixed close delay every attempt:
   D = min(nofilter p50, filtered p10 - inline_close p90 - 15000 ns).
   Printed as `v11 auto close delay: FIXED ... ns`.  If lookup is not done
   at close, the packet is dropped (safe miss).  If lookup is done and
   close finishes before filtered enqueue, receiver enqueues into freed
   object during the 5 ms post-close spin -> leak.
4. Keeps post_close_ns = 5000000, RECLAIM_N reclaim sockets, filter 158
   insns, and progress prints.

Run command (same args as v10; argv[3] close max is ignored when auto
calibration succeeds):
`adb push ~/Downloads/cve-2026-98276-reclaim11 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim11`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim11 30 4095 100000 60000 5000000" | tee ~/Downloads/reclaim11.log`

Expected safe result if no crash: `sent` about 1 per attempt, `mem`
steps up in units of ~17 pages on dangerous-path wins, no panic.

### reclaim11 headset result: panic again between attempts 1 and 500

Log `reclaim11.log` ends after the attempt 1 print (prints every 500).
Startup: CPUs main 0, bind 7, ioctl 6, sender 1, cleanup 5. Filter 158.
v11 timing on CPU 1: nofilter p50 78.8 us, filtered p10 131.1 us,
inline close p90 11.1 us -> fixed close delay 78802 ns. Close then ran
while the receiver was still in the UDP-Lite checksum (before the SELinux
hook). The bug: `sk_filter_trim_cap()` calls `security_sock_rcv_skb()`
BEFORE the BPF filter (`net/core/filter.c:103-108`). `__sk_destruct ->
sk_prot_free -> security_sk_free` sets `sk->sk_security = NULL`
(`selinux_sk_free_security`). `selinux_socket_sock_rcv_skb()` reads
`sksec->sid` unconditionally -> NULL deref -> kernel panic. So any
receiver that has not yet finished the security hook when the socket is
freed panics. A clean leak needs the socket freed AFTER the security hook
and BEFORE the receiver finishes the slow BPF program (v7 stray path).

## Split timing probe: checksum+SELinux vs BPF filter

Source: `test/udp-bpf-timing.c`, prebuilt `dist/udp-bpf-timing`
(12440 bytes, sha256 9f71cb7b047c7c059b795f38b6ba972a090ce78c5fbbffadeb059c0344b713f8).
Safe (no race, no close under traffic). Host run exit 0.

Headset `bpf-timing.log` (CPU 1, 100 samples, 65 KB UDP-Lite, all min/p50
in us):

- no filter (checksum skipped): p50 77.9 (p90 81.5)
- 1-insn RET filter (checksum + SELinux hook): p50 114.5 (p90 116.5)
  -> checksum+SELinux adds ~36.6 us
- 158 LD_W_ABS k=60000 + RET: p50 130.4 (p10 130.2)
  -> BPF filter window = 15.9 us median, 13.7 us conservative
     (slow p10 - base p90)
- k=65000 and k=65004: p50 130.4, same window (~15.9 us)
- close bound filtered (RCU free): p50 7.4 us
- close unbound filtered (inline destruct): p50 8.8 us, p90 10.5 us

## reclaim12: close inside the BPF filter window

Source: `test/cve-2026-98276-reclaim12.c`
Prebuilt: `dist/cve-2026-98276-reclaim12` (40880 bytes, sha256
852076bc243b81ee6ea1fea8174fb9717becd7e13efbe6e19eb918768ea14506).
Host gcc and NDK builds clean, no warnings. Not run on host or headset.

One slow-core sender (CPU 1) as in v11. Startup on the sender CPU:
100 sends with 1-insn RET filter (checksum + SELinux) and 100 sends with
the 158-insn LD filter, plus 40 inline filtered close samples on CPU 0.

- BPF window median = slow p50 - base p50.
- BPF window conservative = slow p10 - base p90.
- Stop with exit 2 if samples fail OR either window < 6000 ns.
- Free target = base p50 + window/4 (early in BPF, leaving room for the
  unknown post-enqueue return tail). Fixed close delay =
  free target - inline close p50 (security_sk_free is near close end).
  Too early is deadly (NULL sk_security); too late is a safe miss
  (receiver enqueued before free, destruct purges it).
- With the probe numbers: base 114500 ns, window 15900 ns,
  inline close 8800 ns -> delay = 109700 ns.
- Trigger keeps post_close 5 ms, reclaim socket on CPU 0, checks, hold.

Run:
`adb push ~/Downloads/cve-2026-98276-reclaim12 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim12`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim12 30 4095 100000 60000 5000000" | tee ~/Downloads/reclaim12.log`

### reclaim12 first run: stopped with exit 2 (false alarm from base p90)

Headset log: media 1-insn p50 114.6 us, p90 250.7 us; 158-insn p50
130.5 us, p10 130.3 us; median BPF window 15.8 us, but the old
"conservative" value slow p10 - base p90 was -120.5 us, so the program
stopped with exit 2 before the trigger. The base p90 was inflated by
about 10% startup/scheduler outliers (calibration had just queued many
RCU/workqueue callbacks), while the 158-insn side was tight.

Fix in the same v12 binary: add a 200 ms settle sleep after calibration,
and compute the conservative window from matched low quantiles
(slow p10 - base p10) instead of slow p10 - base p90. The median check
and the 6000 ns minimum remain. With these numbers the window is
15.8 us median / ~15.9 us p10-p10, and the expected delay is about
109650 ns.

### reclaim12 second run: timing OK, still panicked between 1 and 500

Log: base 1-insn p10 114.2 / p50 114.5 / p90 115.5 us; slow 158-insn
p10 130.1 / p50 130.4 / p90 132.3 us; BPF window 15.9 us median,
15.8 us p10-p10; inline close p50 8.9 us. Fixed delay 109597 ns. Log ends
right after the attempt 1 print (next print attempt 501).

With this delay, close starts ~111 us, security_sk_free (end of inline
destruct) is around ~118-120 us, and the receiver security hook should
finish by ~114.5 us. In warm timing the free should be inside the BPF
window, so the panic points to the sender being slower in the trigger
than in calibration, or to preemption/delay after tx_started.

Key difference: calibration runs back-to-back sends on CPU1 (warm code,
cache and boost), while the trigger sender sleeps ~5 ms between attempts
(one 130 us send per ~5.6 ms cycle). If the cold sender path is even
10-20 us slower, close frees the socket before the receiver reaches the
security hook -> NULL sk_security -> panic. Next check: safe probe with
the same 5 ms idle gap between sends (new optional `idle_us` arg in
`udp-bpf-timing`, host build clean, sha256 3f0760d0...). Compare cold
p50 with the warm log (114.5 / 130.4 us).

### bpf-cold.log confirms the sender is slower with a 5 ms gap

CPU 1, 50 samples, idle_us 5000:

- no filter: p50 88.0 us (warm 77.9)
- 1-insn filter: p50 129.3 us (warm 114.5, +14.8 us), p10 118.5,
  p90 138.9
- 158-insn filter: p50 147.2 us (warm 130.4, +16.8 us), p10 132.0,
  p90 173.0
- BPF window: median 17.9 us, p10-p10 13.5 us
- close bound filtered: 8.3 us p50; inline filtered: 9.4 us p50

So v12 closed at 109.6 us (security_sk_free ~118-120 us), but the cold
sender only reached the SELinux hook at ~129 us. Close freed the socket
before the hook -> NULL sk_security -> panic. Root cause confirmed.

## reclaim13: busy slow-core sender (no sleep between attempts)

Source: `test/cve-2026-98276-reclaim13.c`
Prebuilt: `dist/cve-2026-98276-reclaim13` (41624 bytes, sha256
be30f44f9d603cc07f5c614b10082298e41593232535ebc45fb5abc9e7ed804d).
Host gcc and NDK build clean, no warnings. Not run on host or headset.

Changes from v12:

1. Sender worker no longer waits on a futex when idle. It spins with
   cpu_relax on CPU1 between attempts, keeping CPU1 hot and at the same
   speed as the warm startup calibration. The 158-insn window measured
   warm (15.9 us) then applies to the trigger.
2. Sender measures every sendto duration (start to return, ns) and keeps
   count/sum/min/max/last atomics.
3. Progress lines print `send us: avg=... min=... max=... last=... (n=...)`
   and now print every 100 attempts (was 500) so the send timing is visible
   quickly. Print attempts are safe misses (close is late).
4. Keeps v12 startup calibration, 6000 ns BPF window minimum with exit 2,
   fixed delay formula, and 5 ms post-close spin.

Run:
`adb push ~/Downloads/cve-2026-98276-reclaim13 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim13`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim13 30 4095 100000 60000 5000000" | tee ~/Downloads/reclaim13.log`

### reclaim13 headset result: ran ~2800 attempts, then panic

Startup: base 1-insn p50 116.6 us, slow 158-insn p50 141.0 us, window
24.4 us median / 17.0 us p10-p10, inline close 11.0 us; fixed delay
111667 ns. Progress every 100 attempts showed:

- No crash for ~2800 attempts (about 2500-2700 sends), unlike v12.
- UDP mem bounced between baseline 8 and 25/42 (+17/+34) at several
  progress points)
- sendto duration in the trigger: avg 287-330 us, min 143-179 us,
  max 850-3056 us. Calibration was p50 141 us. So real trigger sends
  are much slower and have 1-3 ms outliers (BPF JIT attach/free TLB
  shootdown IPIs, RCU work, load), even with the busy sender.
- Panic happened between attempt 2801 and 2900, most likely a dangerous
  win on a slow send outlier: close frees the socket before the slow
  receiver reaches the SELinux hook -> NULL sk_security.

Root problem left after busy sender: the 65000-byte UDP-Lite software
checksum is a ~15-36 us interval AFTER lookup and BEFORE the SELinux
hook. Any sender delay that makes close land in this interval panics.

## reclaim14: short checksum (CSCOV=8), long BPF window, sleep post-close

Source: `test/cve-2026-98276-reclaim14.c`
Prebuilt: `dist/cve-2026-98276-reclaim14` (41688 bytes, sha256
802125d7c28d60bcd0ba7eec15e4c1c2fbd80fc6f6548af4b10cea302470de59).
Host gcc and NDK builds clean, no warnings. Not run on host or headset.

Changes from v13:

1. UDPLITE_SEND_CSCOV=8 (was 65000). The UDP-Lite header len/cscov is 8,
   so the deferred checksum covers only the 8-byte header (tiny), while
   the 65000-byte payload still makes each of the 158 LD_W_ABS k=60000
   filter loads walk deep into the skb. The pre-SELinux dangerous interval
   after lookup shrinks from ~15-36 us to about 1-3 us. Most close timing
   now lands either before lookup (safe drop) or after the hook inside or
   after the BPF window.
2. post_close 5 ms wait uses usleep() (was busy spin on CPU0). Keeps CPU0
   idle, lowers heat/throttling, sender CPU1 stays busy.
3. Keeps busy sender on CPU1, startup calibration and exit 2 on BPF
   window < 6000 ns, fixed delay = 1-insn p50 + window/4 - inline close,
   progress every 100 attempts with send-time stats.
4. Startup probes/calibration and trigger both use SEND_CSCOV=8.

Run:
`adb push ~/Downloads/cve-2026-98276-reclaim14 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim14`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim14 30 4095 100000 60000 5000000" | tee ~/Downloads/reclaim14.log`

### reclaim14 headset result: full 30 s, no panic, no hit

4354 attempts / 4964 sends, exit 0, 0 stray, 0 anomaly, mem 4 -> 4
(momentary +17 at attempt 1500 only). Startup: base 1-insn p50 41.2 us,
slow p50 60.4 us, window 19.1 us median / 17.5 p10-p10, inline close
16.9 us, fixed delay 29153 ns.

Send stats in the trigger: avg 220-231 us, min 58.2 us, max 13 ms.
Sent > attempts (4964 vs 4354), so the sender sometimes sent a second
packet while tx_active stayed 1. Close at 29 us mostly unhashed the
socket BEFORE the receiver lookup, so packets hit the no-socket path
(ICMP port unreachable) and were dropped safely. No UAF.

## reclaim15: wider LD_IND BPF window + one send per attempt

Source: `test/cve-2026-98276-reclaim15.c`
Prebuilt: `dist/cve-2026-98276-reclaim15` (42048 bytes, sha256
6e4dbb96d6d1cedd2aa64af5f3816ab67af1d33b2b631269df7b45608b5f322b).
Host gcc and NDK builds clean, no warnings. Not run on host or headset.

Changes from v14:

1. Slow filter is now LD_W_ABS k=60000 + TAX + N x LD_W_IND (dynamic
   offset X+k wraps to 60000) + RET accept. LD_IND expands to fewer
   eBPF insns per classic insn than LD_ABS (tested on host: 150 LD_IND
   delivered 80/80; conversion works, attach auto-shrinks to optmem).
   With optmem_max 20480 this should fit about 280 LD_IND calls instead
   of 158 LD_ABS calls -> BPF window about 1.8x wider (~30-35 us).
2. Close delay now uses win_med/2 (middle of BPF window), not /4. This
   starts close later, after lookup (so no ICMP drop), and still frees
   inside the wider BPF window.
3. Sender uses a generation counter tx_gen: exactly one sendto per
   attempt, even if main is briefly preempted. Removes tx_active double
   sends.
4. Keeps SEND_CSCOV=8 short checksum, busy sender CPU1, usleep post-close
   5 ms, progress every 100 attempts with send stats, exit 2 on BPF
   window < 6000 ns.

Run:
`adb push ~/Downloads/cve-2026-98276-reclaim15 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim15`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim15 30 4095 100000 60000 5000000" | tee ~/Downloads/reclaim15.log`

### reclaim15 headset result: UAF hits seen, then panic at ~4100

- Startup: base p50 40.1 us, slow LD_IND p50 63.4 us, BPF window
  23.3 us (p10-p90 0.7 us), inline close 8.9 us, fixed delay 42812 ns.
- 4101 attempts (up to t=23.85 s), one send per attempt (sent == attempts).
  Send avg ~79 us, min 69-74 us -> lookup works, no ICMP drop path.
- UDP mem rose in steps of +17 pages repeatedly: +17 at attempt 100,
  +34 at 200, +51 at 800/1500/1600, +68 at 1300/1900/2000, +85 at 1700,
  +102 at 2600/2700, +136 at 2900, +119 at 3100, +153 at 3900, +170 at
  4000. Each +17 is one UAF enqueue into the freed-before-reclaim socket
  (about 10 hits in 23.8 s), so v15 did land the UAF write many times.
- No stray packet on the reclaimed unbound socket because post_close wait
  was 5 ms: receivers finished in the still-freed object and were lost.
- Kernel panicked between attempt 4101 and 4200 (no RESULT). Likely a
  UAF receiver landed during close destructor (inet_sock_destruct WARN_ON
  sk_rmem_alloc/forward_alloc) or the freed slab page was reused by
  someone else while the receiver wrote into it.
- Race rate ~10/4101 = 0.24%. The safe test program won the same
  bind()+ioctl() race at ioctl delay 1300 ns on the same CPU pair (7/6).
  v15 swept 0..10.7 us in 50 ns steps, so only ~1 in 215 attempts used
  the winning delay. Fixing/narrowing the delay around 1300 ns should
  raise the race win rate a lot.

## reclaim16: guarded slab + narrow fast race wait + early free target

Source: `test/cve-2026-98276-reclaim16.c`
Prebuilt: `dist/cve-2026-98276-reclaim16` (42912 bytes, sha256
4315bc08b85935b9741de1de24a44717e19cde3e2dc49cdaf980f41e9a13a7c3).
Host gcc and NDK builds clean, no warnings. Not run on host or headset.

Changes from v15:

1. Two guard UDP-Lite sockets are created right after the race socket and
   kept open through close and reclaim. They keep its slab page alive in
   the UDP cache, so the page is not returned to the page allocator and
   the immediate reclaim `socket()` on CPU 0 reuses the freed slot.
2. Race wait_ns default is a narrow sweep 1200..1400 ns step 25 ns
   (9 values, includes the 1300 ns winning delay from the headset test).
   Optional argv[6] fixes wait_ns to one value (0 = narrow sweep).
3. Close delay uses early window margin 3000 ns (free target =
   1-insn p50 + 3000 ns) instead of half window, so about 15 us remain
   after close() for the reclaim `socket()` to initialize the reused slot
   before the receiver finishes BPF. Earlier close starts close() around
   34 us (unhash near 36 us), still after the normal receiver lookup.
4. On the first stray packet, print it and exit immediately instead of
   running more risky attempts.
5. Prints `kptr_restrict` and the first `/proc/kallsyms` line at startup
   (safe read) to check if KASLR addresses are readable.
6. Use argv[5] = 0 for immediate reclaim (no 5 ms sleep).

Run (immediate reclaim, narrow wait sweep):
`adb push ~/Downloads/cve-2026-98276-reclaim16 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim16`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim16 30 4095 100000 60000 0" | tee ~/Downloads/reclaim16.log`

### reclaim16 headset result: fast race wins, still no stray, panic at ~2300

- Startup: 282-insn slow filter; base p50 54.1 us, slow p50 67.4 us,
  BPF window 13.3 us (p10-p10 20.1 us), idle inline close 12.3 us;
  fixed close delay 44824 ns; kptr_restrict and /proc/kallsyms denied
  (errno 13, SELinux); /proc/sys/net/core/bpf_* also denied.
- 2301+ attempts in 4.2 s (~550/s), much faster than v15.
- UDP mem jumped at once: +68 at attempt 100 (4 hits in 0.16 s), then
  oscillated between +36 and +141 pages. The narrow 1200..1400 ns wait
  sweep clearly raises the race win rate to a few percent. The drops
  show some queued packets were later freed by cleanup or were transient,
  not all permanent leaks.
- No stray was printed, and the main check/50 us hold is shorter than the
  in-run sender time (avg 140-157 us, max 3.4 ms). A live hit that arrives
  after the 50 us hold can be drained by the cleanup thread and lost.
- Close in run took 21-32 us (idle 12 us). With v16 fixed delay, the
  actual free time was ~66-75 us, near or past the slow-filter p50, so
  most hits enqueued into the freed slot before socket() returned (leak),
  not into the live reclaimed socket. Kernel panicked again between
  attempt 2301 and 2400.

## reclaim17: adaptive close timing, longer open hold, extra leak probes

Source: `test/cve-2026-98276-reclaim17.c`
Prebuilt: `dist/cve-2026-98276-reclaim17` (sha256
49a5e420636f80cf98b18c7b7f5304441252f6e460ad8a7cc2c34aa021c57887).
Host gcc and NDK builds clean. Not run on headset.

Changes from v16:

1. Close delay is adaptive: free target = 1-insn p50 + 3000 ns; each
   attempt delay = free_target - close_est. close_est is an EWMA of the
   measured close() time (starts at idle p50, floor 15 us delay). In v16
   the 21-32 us in-run close pushed the real free time 10-20 us later
   than the idle estimate. This makes the free happen earlier while BPF
   is still running, so the reclaim socket() can finish first.
2. Hold the reclaimed socket open for 2 ms (usleep) instead of 50 us
   spin, then check again. In-run sender time is 140-157 us average and
   up to 3.4 ms, so 50 us was too short to see late live hits.
3. Startup also prints the first `/proc/modules` line and the first three
   `/proc/net/udp` lines. `/proc/modules` uses `%px` (raw module base)
   and `/proc/net/udp` uses `%pK`; these probes show if any kernel/heap
   address is readable without CAP_SYSLOG.

Run:
`adb push ~/Downloads/cve-2026-98276-reclaim17 /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/cve-2026-98276-reclaim17`
`adb shell "/data/local/tmp/cve-2026-98276-reclaim17 30 4095 100000 60000 0" | tee ~/Downloads/reclaim17.log`

### reclaim17 headset result: STRAY PACKET HIT (live UAF reuse)

- Startup: base p50 39.8 us, slow p50 63.8 us, BPF window 24.0 us;
  idle inline close 9.1 us; adaptive close delay ~33 us; free target 42.8 us;
  in-run close 10.4 us, reclaim socket() 17.6 us, sender avg 75.8 us.
- Leak probes: both hidden. `/proc/modules` prints `wlan ... Live
  0x0000000000000000`; `/proc/net/udp` pointer column is all zeros.
- **STRAY HIT at attempt 3993, t=11.36 s**: `when=immediate newfd[0]`
  received 64 bytes of `0x41` from `127.0.0.1:49269` (the race socket's
  old port), with `wait_ns=1325`, `close_delay_ns=33497`. The program exited
  right after the hit to avoid more risky closes. No panic, no anomaly.
- 3993 attempts in 11.45 s (349/s), no packet drops (3993 sent).
- UDP mem: before 9, after 27 (+18 pages) = one confirmed live hit plus
  pre-reclaim leak(s); interim progress shows +17 steps around attempts
  1100-1500 and 3700-3900 (pre-reclaim UAF writes into the freed slot).
- Timing shows why live hits are rare (~1 per 4000): free at ~43.9 us,
  socket() returns ~61.5 us, slow receiver finishes ~63.8 us, so the live
  window is only ~2.3 us. Earlier UAF hits (freer target) enqueued into the
  freed slot before socket() returned and leaked 17 pages instead.

## Safe leak/capability probe (next step)

Source: `test/probe-leaks.c`, binary `dist/probe-leaks`.
Checks `/proc/self/pagemap` PFN visibility, `/proc/modules` / `/proc/net/udp` /
`/dev/kmsg` / `/proc/1/root/proc/kallsyms`, AF_PACKET/AF_INET raw sockets,
io_uring, user namespaces, and CapEff. No trigger, no risky close.

Run:
`adb push dist/probe-leaks /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/probe-leaks`
`adb shell /data/local/tmp/probe-leaks | tee ~/Downloads/probe-leaks.log`

Run:
`adb shell "/data/local/tmp/cve-2026-98276-reclaim17 30 4095 100000 60000 0" | tee ~/Downloads/reclaim17.log`

### probe-leaks headset result: all main leak paths blocked except perf

- `/proc/self/pagemap`: present bit set, PFN = 0 (no physical addresses).
- `/proc/sys/kernel/perf_event_paranoid = -1` (readable).
- `/proc/sys/kernel/kptr_restrict`, `/dev/kmsg`, `/proc/1/root/proc/kallsyms`:
  open denied errno 13.
- `/proc/net/udp`: pointer column all zeros.
- `AF_PACKET SOCK_RAW`: EACCES errno 13; `AF_INET SOCK_RAW`: EPERM.
- `io_uring_setup`: ENOSYS errno 38; `unshare(CLONE_NEWUSER)`: EINVAL.
- `CapEff=0`, `Seccomp=0`.

## Safe perf probe (next step)

Source: `test/probe-perf.c`, binary `dist/probe-perf`.
Tests `perf_event_open` for software CPU clock, task clock with kernel
callchain, and hardware CPU cycles. If it opens, maps the ring and prints
sample IPs, marking kernel addresses. No trigger, safe to run.

Run:
`adb push ~/Downloads/probe-perf /data/local/tmp/`
`adb shell chmod 755 /data/local/tmp/probe-perf`
`adb shell /data/local/tmp/probe-perf | tee ~/Downloads/probe-perf.log`

## Test program: IP_OPTIONS LSRR/SSRR (fix ff21360ed0f8)

Source: `test/ipopts-srr-test.c`
Prebuilt aarch64 Android binary: `dist/ipopts-srr-test` (NDK r27c, API 29,
dynamic PIE, links `libc.so` and `libdl.so`).

What it does: calls `setsockopt(IP_OPTIONS)` on fresh UDP and TCP sockets.
Two baselines (empty list, and `NOP,NOP,NOP,END`) must return 0. Then it
tries six valid source-route lists: LSRR and SSRR with 127.0.0.1 (1 hop),
LSRR and SSRR with 10.0.0.1,10.0.0.2 (2 hops), and LSRR/SSRR on TCP. For an
accepted list it reads the stored option back with `getsockopt(IP_OPTIONS)`.
It sends no packets.

- Exit 0: at least one LSRR/SSRR list was accepted -> fix is MISSING.
- Exit 1: all LSRR/SSRR lists got `EPERM`, baselines passed -> fix present.
- Exit 2: baseline failed (SELinux or seccomp), `socket()` failed, or an
  unexpected errno appeared (for example `EACCES` = SELinux blocked it).

Why the results differ: the fix in cip137 adds this to
`ip_options_get_finish()`:

```c
if (opt->opt.srr && !ns_capable(net->user_ns, CAP_NET_RAW)) {
    kfree(opt);
    return -EPERM;
}
```

Build 300's `ip_options_get_finish()` has no such check, so uid 2000 without
`CAP_NET_RAW` should get `setsockopt() = 0`.

Checked on the sandbox host (kernel `7.0.0-38-generic`): the program built
with gcc and with the NDK clang, ran on x86-64, and reported `EPERM` on all
six source-route lists with both baselines passing. That host kernel already
has the fix. I did not run the aarch64 binary (no emulator in the sandbox)
and did not run it on the headset; the build-300 branch (`setsockopt() = 0`)
is untested.

**Run on the headset (28 Dec 2026, build 300):** exit code 0. Both baselines
passed. All six LSRR/SSRR lists were accepted (`setsockopt() = 0`) and read
back intact with `getsockopt(IP_OPTIONS)`. CapEff was `0x0` (no
`CAP_NET_RAW`). **Fix ff21360ed0f8 is confirmed missing on build 300.**

Run on the headset:

```sh
adb push ipopts-srr-test /data/local/tmp/
adb shell chmod 755 /data/local/tmp/ipopts-srr-test
adb shell /data/local/tmp/ipopts-srr-test; echo exit=$?
```

## Safe INET_DIAG uninitialized-field leak (next KASLR step)

Source: `test/probe-diag.c` and `test/leak-diag.c`.
Prebuilt aarch64 binaries: `dist/probe-diag` (sha256
`8cc351c68d41e7c3d956e947bf68fa0df57a107fb71d7ba2b53e6b25103b6f84`) and
`dist/leak-diag` (sha256
`4fd3e486f938c9c3083d3dd50bf817c43ae35460789b1450c3237fc4a6cbb5f7`).

Finding from build-300 `net/ipv4/inet_diag.c`: `inet_sk_diag_fill()` calls
`nlmsg_put(skb, ..., sizeof(*r), ...)` and fills the message field by field.
For UDP/UDP-Lite (`icsk == NULL`) it jumps to `handler->idiag_get_info()` and
never writes `r->idiag_expires` at `struct inet_diag_msg` offset 52.
`udp_diag_get_info()` writes only `idiag_rqueue` (offset 56) and
`idiag_wqueue` (offset 60). `nlmsg_put()` does not zero the message payload.
The target `inet_sk_diag_fill()` disassembly matches this source.

With a UDP-Lite dump request (`SOCK_DIAG_BY_FAMILY | NLM_F_DUMP`,
family `AF_INET`, protocol 136) and `idiag_ext = 1 << (INET_DIAG_MEMINFO-1)`,
each message has this exact size on build 300:

- NLMSG header: 16 bytes
- `struct inet_diag_msg`: 72 bytes
- `INET_DIAG_SHUTDOWN` attr (always added): 8 bytes
- `INET_DIAG_MEMINFO` attr: 20 bytes
- total: 116 bytes (4-byte aligned, no padding)

The first dump reply skb is allocated by `netlink_dump()` with
`alloc_skb(3776, GFP_KERNEL)`. `NLMSG_GOODSIZE = SKB_WITH_OVERHEAD(4096) = 3776`;
the data buffer comes from `kmalloc-4096`, whose slab order is 3 (8 objects of
4096 bytes per 32768-byte block). The target IPv4 UDP-Lite socket cache object
is 1152 bytes (`struct udp_sock`, 28 objects per order-3 block). Both use the
same block order, so a freed UDP-Lite slab block can return from buddy as a
`kmalloc-4096` slab.

Each reply contains 32 messages (32 * 116 = 3712 bytes). The uninitialized
`idiag_expires` field of message `i` starts at buffer offset
`W_i = 116*i + 68`. For a target UDP-Lite block page `p` (0..7), the copied
word comes from old socket offset
`T = 4096*p + W_i` with slot `T / 1152` and in-object offset `T % 1152`.
Important exact windows (window `i`, page `p` -> old field):

- `i=13, p=3`: slot 12 offset `0x28` = `sk_prot` low 32 bits
- `i=2,  p=5`: slot 18 offset `0x2c` = `sk_prot` high 32 bits
- `i=3,  p=4`: slot 14 offset `0x2a0` = `sk_data_ready` low 32 bits
- `i=24, p=2`: slot 9 offset `0x2a4` = `sk_data_ready` high 32 bits
- `i=23, p=3`: slot 13 offset `0x30` = `sk_net` low 32 bits
- `i=12, p=5`: slot 19 offset `0x34` = `sk_net` high 32 bits
- `i=21, p=0`: slot 2 offset `0xc8` = receive queue next low 32 bits
- `i=10, p=2`: slot 8 offset `0xcc` = receive queue next high 32 bits
- `i=31, p=0`: slot 3 offset `0xd0` = receive queue prev low 32 bits
- `i=20, p=2`: slot 9 offset `0xd4` = receive queue prev high 32 bits
- `i=0,  p=1`: slot 3 offset `0x2c4` = `sk_destruct` high 32 bits

Old unbound UDP-Lite sockets keep these pointers after synchronous close
(no `SOCK_RCU_FREE`): `sk_prot = udplite_prot` (link `0xffffff8009d17928`),
`sk_net = &init_net` (link `0xffffff8009d0e180`), `sk_data_ready =
sock_def_readable` (link `0xffffff8008d42550`), `sk_destruct =
udp_destruct_sock` (link `0xffffff8008e354f8`). Their receive-queue head
still points to itself. SLUB writes only its freelist pointer at offset
`0x240` on free; the leaked offsets do not overlap it. The kmalloc-4096 slab
freelist is at offset 2048 of each page and the `skb_shared_info` is at offset
3776; neither overlaps any `W_i` (max 3664).

Build 300 KASLR for `ARM64_VA_BITS=39`: the arm64 offset is
`BIT(36) + (seed & ((1<<37)-1) & ~(2MB-1))`, so it is 2MB aligned in
`[0x1000000000, 0x2fffe00000]`. `dist/leak-diag` does the following:

1. Pins to one CPU and raises `RLIMIT_NOFILE`.
2. Creates 64 bound IPv4 UDP-Lite generator sockets so the dump has 32
   messages in each first data chunk.
3. Holds 128 `NETLINK_SOCK_DIAG` first replies to drain existing
   `kmalloc-4096` free objects.
4. Allocates 561 unbound UDP-Lite sockets (20 full 28-object blocks) and
   closes them synchronously.
5. Sends 256 fresh UDP-Lite dump requests without receiving first, so their
   first replies allocate 256 kmalloc-4096 objects and consume the freed
   order-3 blocks.
6. Receives every reply with a 3776-byte buffer (keeps `max_recvmsg_len` at
   3776), parses every message, collects all raw `idiag_expires` words, and
   matches low 21 bits and high 32 bits against `udplite_prot`, `init_net`,
   `sock_def_readable`, and `udp_destruct_sock`.

It also prints any valid reconstructed full pointer and `KASLR_OFFSET`.
It does not send packets to a freed socket and does not trigger
CVE-2026-98276.

Host check: both files compile with gcc and the NDK clang (no warnings), and
both ran on the x86-64 host. The host kernel initializes `idiag_expires` to
zero (and uses a different message layout), so the host run printed no leak
candidates and exited 0. The build-300 target behavior and SELinux netlink
access are not yet tested on the headset.

Run `probe-diag` first to check that `NETLINK_SOCK_DIAG` is allowed; then run
`leak-diag` (safe, no UAF trigger):

```sh
adb push ~/Downloads/probe-diag /data/local/tmp/probe-diag
adb push ~/Downloads/leak-diag /data/local/tmp/leak-diag
adb shell chmod 755 /data/local/tmp/probe-diag /data/local/tmp/leak-diag
adb shell /data/local/tmp/probe-diag 2>&1 | tee ~/Downloads/probe-diag.log
adb shell /data/local/tmp/leak-diag 1 2>&1 | tee ~/Downloads/leak-diag.log
```

If `leak-diag` prints `KASLR_OFFSET=...`, that offset applies to every link
symbol above (runtime = link + offset). Send the full `leak-diag.log`; it also
contains all raw candidate values and high32 values needed to recover the
socket block address from the queue self-pointers.

## Limits of this comparison

- I had no headset. Reachability comes from the build-300 kernel config and
  Android 12 SELinux policy, plus the syscall paths in the Meta source tree.
  An SELinux rule I missed could change a "reachable" entry.
- The hunk check for the 276 Meta-modified files is heuristic (added lines
  compared with the build-300 source). Every entry listed as missing above
  was then read in the build-300 source by hand. The list is not a full
  audit of all 2232 commits; it covers the subsystems and files that uid 2000
  can invoke.
