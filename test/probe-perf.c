#define _GNU_SOURCE
#include <errno.h>
#include <fcntl.h>
#include <linux/perf_event.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/mman.h>
#include <sys/syscall.h>
#include <unistd.h>

static int perf_open(struct perf_event_attr *pe, pid_t pid, int cpu, int group_fd,
		     unsigned long flags)
{
	return (int)syscall(__NR_perf_event_open, pe, pid, cpu, group_fd, flags);
}

static int try_event(const char *name, uint32_t type, uint64_t config,
		     int with_callchain)
{
	struct perf_event_attr pe;
	int fd;

	memset(&pe, 0, sizeof(pe));
	pe.type = type;
	pe.size = sizeof(pe);
	pe.config = config;
	pe.sample_period = 100000;
	pe.sample_type = PERF_SAMPLE_IP | PERF_SAMPLE_TID;
	pe.disabled = 1;
	pe.exclude_user = 0;
	pe.exclude_kernel = 0;
	pe.wakeup_events = 1;
	if (with_callchain) {
		pe.sample_type |= PERF_SAMPLE_CALLCHAIN;
		pe.exclude_callchain_user = 1;
	}
	errno = 0;
	fd = perf_open(&pe, 0, -1, -1, 0);
	printf("perf_event_open %-28s fd=%d errno=%d (%s)\n",
	       name, fd, errno, strerror(errno));
	if (fd < 0)
		return -1;
	{
		size_t pg = 4096;
		size_t npages = 9;
		struct perf_event_mmap_page *meta;
		void *map;

		errno = 0;
		map = mmap(NULL, pg * (npages + 1), PROT_READ | PROT_WRITE,
			   MAP_SHARED, fd, 0);
		if (map == MAP_FAILED) {
			printf("  perf mmap failed errno=%d (%s)\n", errno,
			       strerror(errno));
			close(fd);
			return -1;
		}
		meta = (struct perf_event_mmap_page *)map;
		printf("  perf mmap ok meta=%p data_offset=%llu data_size=%llu\n",
		       (void *)meta, (unsigned long long)meta->data_offset,
		       (unsigned long long)meta->data_size);
		ioctl(fd, PERF_EVENT_IOC_RESET, 0);
		ioctl(fd, PERF_EVENT_IOC_ENABLE, 0);
		{
			volatile uint64_t x = 1;
			int i;

			for (i = 0; i < 200000; i++)
				x = x * 6364136223846793005ull + 1;
			(void)x;
		}
		ioctl(fd, PERF_EVENT_IOC_DISABLE, 0);
		{
			uint64_t head = meta->data_head;
			uint64_t tail = meta->data_tail;
			uint64_t base = (uintptr_t)map + meta->data_offset;
			uint64_t size = meta->data_size;
			int shown = 0;
			int total = 0;
			int kernel_ips = 0;

			printf("  ring data_head=%llu data_tail=%llu data_size=%llu\n",
			       (unsigned long long)head,
			       (unsigned long long)tail,
			       (unsigned long long)size);
			while (tail < head && total < 10000) {
				uint8_t *p = (uint8_t *)(uintptr_t)base +
					     (tail % size);
				struct perf_event_header h;

				if (tail % size + sizeof(h) > size)
					break;
				memcpy(&h, p, sizeof(h));
				if (h.size < sizeof(h) || tail + h.size > head)
					break;
				if (h.type == PERF_RECORD_SAMPLE) {
					uint64_t ip = 0;
					uint32_t pid = 0, tid = 0;
					uint64_t pos = sizeof(h);
					size_t off = (size_t)(tail % size) +
						     pos;

					if (off + 16 <= size) {
						memcpy(&ip, (uint8_t *)base + off,
						       8);
						off += 8;
						memcpy(&pid,
						       (uint8_t *)base + off, 4);
						off += 4;
						memcpy(&tid,
						       (uint8_t *)base + off, 4);
						off += 4;
						if (with_callchain && off + 8 <= size) {
							uint64_t nr = 0, j;

							memcpy(&nr,
							       (uint8_t *)base + off, 8);
							off += 8;
							if (nr > 64)
								nr = 64;
							for (j = 0; j < nr && off + 8 <= size;
							     j++, off += 8) {
								uint64_t cip = 0;

								memcpy(&cip,
								       (uint8_t *)base + off, 8);
								if ((cip >> 48) == 0xffff)
									kernel_ips++;
							}
						}
					}
					{
						int is_kern =
							(ip >> 48) == 0xffff;

						if (is_kern)
							kernel_ips++;
						if (shown < 20) {
							printf("  sample ip=%016llx pid=%u tid=%u%s\n",
							       (unsigned long long)ip,
							       pid, tid,
							       is_kern ? " KERNEL" : "");
							shown++;
						}
					}
				}
				tail += h.size;
				total++;
			}
			printf("  records=%d kernel_ips=%d\n", total,
			       kernel_ips);
		}
		munmap(map, pg * (npages + 1));
	}
	close(fd);
	return 0;
}

int main(void)
{
	setvbuf(stdout, NULL, _IONBF, 0);
	printf("safe perf test\n");
	try_event("SW_CPU_CLOCK", PERF_TYPE_SOFTWARE, PERF_COUNT_SW_CPU_CLOCK, 0);
	try_event("SW_TASK_CLOCK_CC", PERF_TYPE_SOFTWARE, PERF_COUNT_SW_TASK_CLOCK,
		  1);
	try_event("HW_CPU_CYCLES", PERF_TYPE_HARDWARE, PERF_COUNT_HW_CPU_CYCLES,
		  0);
	printf("perf test done\n");
	return 0;
}
