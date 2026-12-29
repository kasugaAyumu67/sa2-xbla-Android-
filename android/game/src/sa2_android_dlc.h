#pragma once
// DLC packages for the Android build. Ported from reNut's installer (sa2-nx app/src/renut_engine/dlc_install.h).
//
// At startup every file in the DLC folder (<app folder>/dlc, filled by the launcher's DLC importer) is looked at: an
// Xbox Live package (LIVE, PIRS or CON) of marketplace content (type 2) for Sonic Adventure 2 is installed into the
// user data folder, as the console's own install would, the first time it is seen. The package file stays where it is.

#include <filesystem>

namespace rex {
class Runtime;
}

namespace sa2::dlc {

// Call once the runtime is set up and before the game module starts (ReXApp::OnPostSetup). dlc_folder is the folder of
// packages; user_data_root is the runtime's user data folder, where an installed package's header is written.
void InstallPackages(rex::Runtime* runtime, const std::filesystem::path& dlc_folder,
                     const std::filesystem::path& user_data_root);

}  // namespace sa2::dlc
