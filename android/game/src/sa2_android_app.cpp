// Sonic Adventure 2 on Android, on the ReXGlue v0.10 SDK of sa2-nx (with android/sdk-patches). Only the Android
// build compiles this file (android/game/CMakeLists.txt). The desktop build is sa2-nx's app/.
#if defined(__ANDROID__)

#include <chrono>
#include <cstdlib>
#include <filesystem>
#include <memory>
#include <thread>

#include <rex/cvar.h>
#include <rex/filesystem.h>
#include <rex/logging.h>
#include <rex/rex_app.h>
#include <rex/system/static_modules.h>

#include "generated/renut_init.h"  // PPCImageConfig, from the codegen (codegen/renut_manifest.toml)
#include "sa2_android_dlc.h"
#include "sa2_android_prepare.h"

namespace rex::system {
class XThread;
}

// XAM's license mask (kernel.license_mask) has bit 0 set when the game is bought. Android ships only the full
// game, so the value is forced on every start, as the other Android ports do.
constexpr const char* kSa2LicenseMask = "1";

// The stage module (gd/DLL/xbox 360/Data_DLL.xex), linked into this library by CMakeLists.txt (sa2_data_dll). Its two
// entry points are renamed at link time; they are registered here, before the game asks the kernel for the module,
// under the name the generated module registry uses. Without this the game stops with "module has no registered code".
extern "C" void ReXModule_Register_renut_Data_DLL(rex::runtime::IModuleRegistrar* registrar);
extern "C" const rex::PPCImageInfo* ReXModule_GetImageInfo_renut_Data_DLL();

class Sa2AndroidApp : public rex::ReXApp {
 public:
  using rex::ReXApp::ReXApp;

  // The save folder and the settings file keep sa2-nx's names ("sa2", sa2.toml).
  static std::unique_ptr<rex::ui::WindowedApp> Create(rex::ui::WindowedAppContext& ctx) {
    rex::system::RegisterStaticModule("renut_Data_DLL", ReXModule_Register_renut_Data_DLL,
                                      ReXModule_GetImageInfo_renut_Data_DLL);
    return std::unique_ptr<Sa2AndroidApp>(new Sa2AndroidApp(ctx, "sa2", PPCImageConfig));
  }

 protected:
  // GameActivity sets REX_APP_FOLDER to the app's files folder. The SDK's executable folder is the read-only native
  // library directory on Android, so every path is given here.
  void OnConfigurePaths(rex::PathConfig& paths) override {
    const char* folder = std::getenv("REX_APP_FOLDER");
    if (!folder || !*folder) return;  // not started by GameActivity: the SDK's defaults
    const std::filesystem::path app(folder);
    paths.game_data_root = app / "game";
    paths.user_data_root = app / "user";
    paths.cache_root = app / "cache";
    paths.config_path = app / "sa2.toml";
    // The DLC packages the launcher imports (sa2_android_dlc.cpp) are installed into this user data folder.
    dlc_folder_ = app / "dlc";
    user_data_root_ = paths.user_data_root;
  }

  // The DLC packages are installed before the game module starts (the runtime is up by now).
  void OnPostSetup() override { sa2::dlc::InstallPackages(runtime(), dlc_folder_, user_data_root_); }

  void OnPostInitLogging() override {
    SetDefault("gpu_plugin", "xenos");
    // The game binds an empty ("invalid") texture fetch constant on almost every draw; treated as an error, each one
    // counts as a failed texture (log: invalid texture bindings per frame in the 60 fps stages). The real hardware
    // reads it as empty, so the game is allowed to do the same. Applies only when the player has not changed it.
    SetDefault("gpu_allow_invalid_fetch_constants", "true");
    ForceFlag("license_mask", kSa2LicenseMask);
  }

  // Shader preparation (sa2_android_prepare.h): while the route runs, a watcher writes the progress for the launcher;
  // when the route has ended, it asks the app to quit, and the normal shutdown below writes the end mark.
  void OnPostLaunchModule(rex::system::XThread* thread) override {
    (void)thread;
    if (!sa2::prepare::Active()) return;
    std::thread([this] {
      while (true) {
        sa2::prepare::WriteProgress();
        if (sa2::prepare::Finished()) break;
        std::this_thread::sleep_for(std::chrono::milliseconds(500));
      }
      sa2::prepare::WriteProgress();
      app_context().CallInUIThread([this] { app_context().QuitFromUIThread(); });
    }).detach();
  }

  void OnShutdown() override {
    // After the game has stopped: the SDK has written its shader storage and saved the driver cache.
    sa2::prepare::WriteDone();
  }

 private:
  std::filesystem::path dlc_folder_;      // <app folder>/dlc; empty when not started by GameActivity
  std::filesystem::path user_data_root_;  // the runtime's user data folder

  // Applies only when the player has not set the value (same rule as the other ports).
  static void SetDefault(const char* name, const char* value) {
    if (rex::cvar::GetFlagInfo(name) == nullptr) return;  // not registered in this build
    if (rex::cvar::HasNonDefaultValue(name)) return;      // set explicitly: keep it
    rex::cvar::SetFlagByName(name, value);
  }

  static void ForceFlag(const char* name, const char* value) {
    if (rex::cvar::GetFlagInfo(name) == nullptr) return;  // not registered in this build
    rex::cvar::SetFlagByName(name, value);
  }
};

REX_DEFINE_APP(renut, Sa2AndroidApp::Create)

#endif  // __ANDROID__
