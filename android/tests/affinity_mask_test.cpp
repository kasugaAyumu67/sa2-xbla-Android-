#include <cstdio>
#include <vector>
#include <algorithm>
#include <sched.h>
#include <unistd.h>

// sa2-xbla (0028): pins the host threads of the game to the big cores, with the rule of MarathonRecomp-Android
// (TECHNICAL.md, section 5): a core is "little" below half the capacity of the strongest one; pinning happens only
// when little cores exist and at least three other cores remain, otherwise every core is kept. Capacity comes from
// sysfs cpu_capacity, or from cpuinfo_max_freq when cpu_capacity is missing. Marathon measured the game thread's CPU
// time halved on a Tensor G2 whose main and render threads ran on the little cores.
static long AndroidReadCpuValue(long cpu, const char* name) {
  char path[160];
  snprintf(path, sizeof(path), "/sys/devices/system/cpu/cpu%ld/%s", cpu, name);
  long value = 0;
  if (FILE* file = fopen(path, "r")) {
    if (fscanf(file, "%ld", &value) != 1) {
      value = 0;
    }
    fclose(file);
  }
  return value;
}

static cpu_set_t AndroidBigCoresMask() {
  static const cpu_set_t mask = [] {
    cpu_set_t all;
    CPU_ZERO(&all);
    const long count = sysconf(_SC_NPROCESSORS_CONF);
    for (long i = 0; i < count; ++i) {
      CPU_SET(int(i), &all);
    }
    if (count <= 0) {
      return all;
    }
    std::vector<long> capacity(size_t(count), 0);
    bool has_capacity = true;
    for (long i = 0; i < count; ++i) {
      capacity[size_t(i)] = AndroidReadCpuValue(i, "cpu_capacity");
      if (capacity[size_t(i)] <= 0) {
        has_capacity = false;
      }
    }
    if (!has_capacity) {
      for (long i = 0; i < count; ++i) {
        capacity[size_t(i)] = AndroidReadCpuValue(i, "cpufreq/cpuinfo_max_freq");
      }
    }
    long max_capacity = 0;
    for (long value : capacity) {
      max_capacity = std::max(max_capacity, value);
    }
    if (max_capacity <= 0) {
      return all;
    }
    cpu_set_t big;
    CPU_ZERO(&big);
    int little_count = 0;
    int big_count = 0;
    for (long i = 0; i < count; ++i) {
      if (capacity[size_t(i)] * 2 < max_capacity) {
        ++little_count;
      } else {
        CPU_SET(int(i), &big);
        ++big_count;
      }
    }
    if (little_count == 0 || big_count < 3) {
      return all;
    }
    return big;
  }();
  return mask;
}


int main() {
  cpu_set_t m = AndroidBigCoresMask();
  std::printf("pinned cpus on this host: %d of %ld\n", CPU_COUNT(&m), sysconf(_SC_NPROCESSORS_CONF));
  return 0;
}
