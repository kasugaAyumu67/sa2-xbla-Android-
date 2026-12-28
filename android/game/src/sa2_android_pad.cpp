// Touch controls for SA2 on Android: the pad that the touch layer (Kotlin, NativeBridge.setPad) fills is merged into the
// game's own pad read, so the game sees touch as the first controller, next to a physical one.
//
// The read is sa2-nx's sub_8290BAB8 (XamInputGetState for the game's pad layer, r3 the pad, r4 the XINPUT_STATE), the
// same hook sa2-nx's app/src/sa2_controls.cpp uses for the desktop and the Switch build. The touch state goes in after
// the original read, so the physical pad keeps every button it presses (buttons are OR-ed; the sticks are replaced only
// when touch moves the left stick).
//
// XINPUT_STATE in guest memory (big-endian): +0 the packet number, +4 the buttons, +6 LT, +7 RT, +8 LX, +10 LY.
// XInput masks: A 0x1000, B 0x2000, X 0x4000, Y 0x8000, START 0x0010.
#if defined(__ANDROID__)

#include <jni.h>

#include <atomic>
#include <cstdint>
#include <cstring>

#include <rex/hook.h>
#include <rex/ppc.h>

namespace {

std::atomic<uint16_t> g_touch_buttons{0};
std::atomic<int16_t> g_touch_lx{0};
std::atomic<int16_t> g_touch_ly{0};

constexpr uint32_t kStateButtons = 4, kStateLx = 8, kStateLy = 10;

inline uint16_t Ld16(uint8_t* base, uint32_t addr) {
  uint16_t v;
  std::memcpy(&v, base + addr, 2);
  return __builtin_bswap16(v);
}

inline void St16(uint8_t* base, uint32_t addr, uint16_t v) {
  v = __builtin_bswap16(v);
  std::memcpy(base + addr, &v, 2);
}

}  // namespace

REX_EXTERN(__imp__sub_8290BAB8);
REX_HOOK_RAW(sub_8290BAB8) {
  const uint32_t pad = ctx.r3.u32, state = ctx.r4.u32;
  __imp__sub_8290BAB8(ctx, base);
  if (pad != 0 || ctx.r3.u32 != 0) return;  // touch is the first pad only, and only when the read succeeded

  const uint16_t tb = g_touch_buttons.load(std::memory_order_relaxed);
  const int16_t tlx = g_touch_lx.load(std::memory_order_relaxed);
  const int16_t tly = g_touch_ly.load(std::memory_order_relaxed);
  if (tb == 0 && tlx == 0 && tly == 0) return;

  St16(base, state + kStateButtons, uint16_t(Ld16(base, state + kStateButtons) | tb));
  if (tlx != 0 || tly != 0) {
    St16(base, state + kStateLx, uint16_t(tlx));
    St16(base, state + kStateLy, uint16_t(tly));
  }
}

// NativeBridge.setPad (Kotlin): buttons are XInput bits, the sticks are -32767..32767 with +Y up.
extern "C" JNIEXPORT void JNICALL Java_com_sa2_xbla_NativeBridge_setPad(JNIEnv*, jclass, jint buttons, jint, jint,
                                                                        jint lx, jint ly) {
  g_touch_buttons.store(uint16_t(buttons), std::memory_order_relaxed);
  g_touch_lx.store(int16_t(lx), std::memory_order_relaxed);
  g_touch_ly.store(int16_t(ly), std::memory_order_relaxed);
}

#endif  // __ANDROID__
