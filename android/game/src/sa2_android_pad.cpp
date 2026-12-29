// Touch controls and scripted input for SA2 on Android: the pad that the touch layer (Kotlin, NativeBridge.setPad)
// fills, or the route of the shader preparation (sa2_android_prepare.h), is merged into the game's own pad read, so the
// game sees it as the first controller, next to a physical one.
//
// The read is sa2-nx's sub_8290BAB8 (XamInputGetState for the game's pad layer, r3 the pad, r4 the XINPUT_STATE), the
// same hook sa2-nx's app/src/sa2_controls.cpp uses for the desktop and the Switch build. The state goes in after the
// original read, so a physical pad keeps every button it presses (buttons are OR-ed; the left stick is replaced only
// when touch or the route moves it).
//
// XINPUT_STATE in guest memory (big-endian): +0 the packet number, +4 the buttons, +6 LT, +7 RT, +8 LX, +10 LY.
// XInput masks: UP 0x0001, DOWN 0x0002, LEFT 0x0004, RIGHT 0x0008, START 0x0010, BACK 0x0020, LB 0x0100, RB 0x0200,
// A 0x1000, B 0x2000, X 0x4000, Y 0x8000.
#if defined(__ANDROID__)

#include <jni.h>

#include <atomic>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include <rex/hook.h>
#include <rex/logging.h>
#include <rex/ppc.h>

#include "sa2_android_prepare.h"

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

// ---- The route of the shader preparation -------------------------------------------------------------------------

struct Press {
  double at = 0;            // seconds from the first pad read
  double hold = 0.2;        // how long it is held, from the first poll at or after `at`
  uint16_t buttons = 0;     // XInput bits (0 for a stick)
  int axis = -1;            // 0 left x, 1 left y
  int16_t value = 0;
  double started = -1;      // first poll at or after `at` (-1: not yet)
};

constexpr double kSettleSeconds = 3.0;

std::once_flag g_init_once;
bool g_active = false;
std::string g_dir;
std::vector<Press> g_presses;
bool g_t0_set = false;
std::chrono::steady_clock::time_point g_t0;
std::atomic<int> g_percent{0};
std::atomic<bool> g_finished{false};

// "seconds:button[:hold]", separated by commas, semicolons or spaces (the same syntax as sa2-nx's input_script).
std::vector<Press> Parse(const std::string& text) {
  struct Button {
    const char* name;
    uint16_t bits;
  };
  static const Button kButtons[] = {{"UP", 0x0001}, {"DOWN", 0x0002}, {"LEFT", 0x0004}, {"RIGHT", 0x0008},
                                    {"START", 0x0010}, {"BACK", 0x0020}, {"LB", 0x0100}, {"RB", 0x0200},
                                    {"A", 0x1000}, {"B", 0x2000}, {"X", 0x4000}, {"Y", 0x8000}};
  struct Stick {
    const char* name;
    int axis;
    int16_t value;
  };
  static const Stick kSticks[] = {{"LX+", 0, 32767}, {"LX-", 0, -32767}, {"LY+", 1, 32767}, {"LY-", 1, -32767}};

  std::vector<Press> out;
  size_t at = 0;
  while (at < text.size()) {
    size_t end = text.find_first_of(",; ", at);
    if (end == std::string::npos) end = text.size();
    const std::string item = text.substr(at, end - at);
    at = end + 1;
    const size_t colon = item.find(':');
    if (colon == std::string::npos) continue;
    Press press;
    press.at = std::atof(item.substr(0, colon).c_str());
    std::string name = item.substr(colon + 1);
    if (const size_t hold_at = name.find_first_of(":@"); hold_at != std::string::npos) {
      press.hold = std::atof(name.substr(hold_at + 1).c_str());
      name.resize(hold_at);
    }
    bool known = false;
    for (const Button& b : kButtons) {
      if (name == b.name) {
        press.buttons = b.bits;
        known = true;
      }
    }
    for (const Stick& s : kSticks) {
      if (name == s.name) {
        press.axis = s.axis;
        press.value = s.value;
        known = true;
      }
    }
    if (known) out.push_back(press);
  }
  return out;
}

void Init() {
  std::call_once(g_init_once, [] {
    const char* script = std::getenv("REX_SA2_PREPARE_SCRIPT");
    const char* dir = std::getenv("REX_SA2_PREPARE_DIR");
    if (!script || !*script || !dir || !*dir) return;
    g_presses = Parse(script);
    if (g_presses.empty()) return;
    g_dir = dir;
    g_active = true;
  });
}

// Called once per game pad read (player 1 only) while the route runs: sets the state the route asks for at this
// moment. A press starts at the first read at or after its time, so a game that runs slower than the route is late,
// not out of step, and never misses a press (the same rule as sa2-nx's sa2-nx-ult input script).
void RoutePad(uint16_t& buttons, int16_t& lx, int16_t& ly) {
  const auto now = std::chrono::steady_clock::now();
  if (!g_t0_set) {
    g_t0 = now;
    g_t0_set = true;
  }
  const double t = std::chrono::duration<double>(now - g_t0).count();

  buttons = 0;
  lx = 0;
  ly = 0;
  int done = 0;
  double last_release = 0;
  for (Press& p : g_presses) {
    if (p.started < 0 && t >= p.at) p.started = t;
    if (p.started < 0) continue;
    const double release = p.started + p.hold;
    if (t < release) {
      buttons |= p.buttons;
      if (p.axis == 0) lx = p.value;
      if (p.axis == 1) ly = p.value;
    } else {
      ++done;
    }
    if (release > last_release) last_release = release;
  }
  const int percent = int(100.0 * done / double(g_presses.size()));
  g_percent.store(percent, std::memory_order_relaxed);
  if (done == int(g_presses.size()) && t >= last_release + kSettleSeconds) {
    g_finished.store(true, std::memory_order_relaxed);
  }
}

}  // namespace

namespace sa2::prepare {

bool Active() {
  Init();
  return g_active;
}

bool Finished() { return g_finished.load(std::memory_order_relaxed); }

void WriteProgress() {
  if (!g_active) return;
  if (FILE* f = std::fopen((g_dir + "/prepare.progress").c_str(), "w")) {
    std::fprintf(f, "%d\n", g_percent.load(std::memory_order_relaxed));
    std::fclose(f);
  }
}

void WriteDone() {
  if (!g_active) return;
  if (FILE* f = std::fopen((g_dir + "/prepare.done").c_str(), "w")) {
    std::fprintf(f, "%s\n", Finished() ? "ok" : "stopped");
    std::fclose(f);
  }
}

}  // namespace sa2::prepare

// ---- The hook ----------------------------------------------------------------------------------------------------

REX_EXTERN(__imp__sub_8290BAB8);
REX_HOOK_RAW(sub_8290BAB8) {
  const uint32_t pad = ctx.r3.u32, state = ctx.r4.u32;
  __imp__sub_8290BAB8(ctx, base);
  if (pad != 0 || ctx.r3.u32 != 0) return;  // the route and touch are the first pad only, and only when the read worked

  uint16_t tb;
  int16_t tlx, tly;
  if (sa2::prepare::Active()) {
    RoutePad(tb, tlx, tly);
  } else {
    tb = g_touch_buttons.load(std::memory_order_relaxed);
    tlx = g_touch_lx.load(std::memory_order_relaxed);
    tly = g_touch_ly.load(std::memory_order_relaxed);
  }
  if (tb == 0 && tlx == 0 && tly == 0) return;

  St16(base, state + kStateButtons, uint16_t(Ld16(base, state + kStateButtons) | tb));
  if (tlx != 0 || tly != 0) {
    St16(base, state + kStateLx, uint16_t(tlx));
    St16(base, state + kStateLy, uint16_t(tly));
  }
}

// ---- Phone vibration ---------------------------------------------------------------------------------------------
// The SDK calls sa2_android_phone_rumble with the game's rumble (input_system.cpp, sdk-patches 0019) on every
// XamInputSetState. The values go to NativeBridge.onPhoneRumble (Kotlin), which drives the phone's motor.
extern "C" __attribute__((visibility("default"))) void (*sa2_android_phone_rumble)(uint16_t left, uint16_t right);

namespace {

JavaVM* g_vm = nullptr;
jclass g_bridge = nullptr;  // global reference to com.sa2.xbla.NativeBridge
jmethodID g_on_rumble = nullptr;

// Called on the game's thread (not the Java one): attaches the thread when it is not attached yet.
void PhoneRumble(uint16_t left, uint16_t right) {
  // Counts for sa2.log: every 5 s, and the first pulse. The game thread calls this only.
  static uint64_t calls = 0, on = 0;
  static uint16_t strongest = 0;
  static auto since = std::chrono::steady_clock::now();
  const uint16_t strength = left > right ? left : right;
  ++calls;
  if (strength) {
    ++on;
    if (strength > strongest) strongest = strength;
    static bool announced = false;  // once per run, not once per 5 s window
    if (!announced) {
      announced = true;
      REXLOG_INFO("[sa2] phone rumble: the game's first pulse (motor {} of 65535)", strength);
    }
  }
  const auto now = std::chrono::steady_clock::now();
  if (now - since >= std::chrono::seconds(5)) {
    REXLOG_INFO("[sa2] phone rumble, 5 s: {} calls from the game, {} with a motor on, strongest {} of 65535",
                calls, on, strongest);
    calls = on = 0;
    strongest = 0;
    since = now;
  }
  JavaVM* vm = g_vm;
  if (!vm || !g_bridge || !g_on_rumble) return;
  JNIEnv* env = nullptr;
  bool attached = false;
  if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) {
    if (vm->AttachCurrentThread(&env, nullptr) != JNI_OK) return;
    attached = true;
  }
  env->CallStaticVoidMethod(g_bridge, g_on_rumble, jint(left), jint(right));
  if (env->ExceptionCheck()) env->ExceptionClear();
  if (attached) vm->DetachCurrentThread();
}

}  // namespace

// Loading the library (SDLActivity and NativeBridge both do it) keeps the VM and the Kotlin callback.
extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
  g_vm = vm;
  JNIEnv* env = nullptr;
  if (vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
  if (jclass local = env->FindClass("com/sa2/xbla/NativeBridge")) {
    g_bridge = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    g_on_rumble = env->GetStaticMethodID(g_bridge, "onPhoneRumble", "(II)V");
  }
  if (env->ExceptionCheck()) env->ExceptionClear();
  sa2_android_phone_rumble = PhoneRumble;
  return JNI_VERSION_1_6;
}

// ---- Frame counter (sdk-patches 0021) ----------------------------------------------------------------------------
// The SDK's presenter counts the frames it puts on the screen; the app shows them as fps (GameActivity).
extern "C" __attribute__((visibility("default"))) uint64_t sa2_android_presented_frames;

extern "C" JNIEXPORT jlong JNICALL Java_com_sa2_xbla_NativeBridge_presentedFramesNative(JNIEnv*, jclass) {
  return jlong(__atomic_load_n(&sa2_android_presented_frames, __ATOMIC_RELAXED));
}

// NativeBridge.setPad (Kotlin): buttons are XInput bits, the sticks are -32767..32767 with +Y up.
extern "C" JNIEXPORT void JNICALL Java_com_sa2_xbla_NativeBridge_setPad(JNIEnv*, jclass, jint buttons, jint, jint,
                                                                        jint lx, jint ly) {
  g_touch_buttons.store(uint16_t(buttons), std::memory_order_relaxed);
  g_touch_lx.store(int16_t(lx), std::memory_order_relaxed);
  g_touch_ly.store(int16_t(ly), std::memory_order_relaxed);
}

#endif  // __ANDROID__
