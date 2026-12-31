#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <thread>
#define REXGPU_INFO(fmt, ...) std::printf(fmt "\n", ##__VA_ARGS__)
static uint64_t sa2_android_pipeline_creations = 0;
static uint64_t sa2_android_pipeline_worst_ns = 0;
struct Sa2AndroidPipelineStat {
  uint8_t priority;
  std::chrono::steady_clock::time_point start;
  explicit Sa2AndroidPipelineStat(uint8_t p) : priority(p), start(std::chrono::steady_clock::now()) {}
  ~Sa2AndroidPipelineStat() {
    const uint64_t ns = uint64_t(std::chrono::duration_cast<std::chrono::nanoseconds>(
                                     std::chrono::steady_clock::now() - start).count());
    __atomic_fetch_add(&sa2_android_pipeline_creations, uint64_t(1), __ATOMIC_RELAXED);
    uint64_t worst = __atomic_load_n(&sa2_android_pipeline_worst_ns, __ATOMIC_RELAXED);
    while (ns > worst && !__atomic_compare_exchange_n(&sa2_android_pipeline_worst_ns, &worst, ns, false,
                                                       __ATOMIC_RELAXED, __ATOMIC_RELAXED)) {
    }
    if (ns >= 8000000) {
      REXGPU_INFO("[shader-hitch] pipeline creation took {:.1f} ms (priority {})", double(ns) / 1e6, int(priority));
    }
  }
};

static uint64_t sa2_android_vblank_skipped = 0;
static int mark_count = 0;
static void MarkVblank() { ++mark_count; }
int main() {
  {
    Sa2AndroidPipelineStat fast(1);
  }
  {
    Sa2AndroidPipelineStat slow(3);
    std::this_thread::sleep_for(std::chrono::milliseconds(12));
  }
  std::printf("creations=%llu worst_ms=%.1f\n", (unsigned long long)sa2_android_pipeline_creations,
              double(sa2_android_pipeline_worst_ns) / 1e6);
  // vblank catch-up: interval 10, the game is 9 intervals late -> 4 delivered, 5 skipped, time advances to now
  uint64_t interval_ticks = 10, last_frame_time = 0, current_time = 90;
  uint32_t delivered_this_pass = 0;
  while (current_time - last_frame_time >= interval_ticks) {
    if (delivered_this_pass < 4) {
      MarkVblank();
      ++delivered_this_pass;
    } else {
      __atomic_fetch_add(&sa2_android_vblank_skipped, uint64_t(1), __ATOMIC_RELAXED);
    }
    last_frame_time += interval_ticks;
  }

  std::printf("marks=%d skipped=%llu last=%llu\n", mark_count, (unsigned long long)sa2_android_vblank_skipped,
              (unsigned long long)last_frame_time);
  return 0;
}
