// Installs Sonic Adventure 2 from an Xbox LIVE (STFS) package on Android.
//
// The launcher copies the package the user picked into the app's cache folder first: the SDK cannot read content://
// URIs (sdk-patches 0012). This file then extracts it with the SDK's own STFS reader, rex::filesystem::
// StfsContainerDevice: the same device and the same extraction loop as ContentManager::InstallContent (the install of
// marketplace content on the PC and the Switch). Nothing is decrypted here: the STFS data of an XBLA package is not
// encrypted (Earthworm Jim HD's extractor reads it the same way).
#if defined(__ANDROID__)

#include <jni.h>

#include <algorithm>
#include <cstdio>
#include <exception>
#include <filesystem>
#include <memory>
#include <queue>
#include <span>
#include <string>

#include <rex/filesystem.h>
#include <rex/filesystem/device.h>
#include <rex/filesystem/devices/stfs_container_device.h>
#include <rex/filesystem/entry.h>
#include <rex/filesystem/file.h>
#include <rex/string.h>
#include <rex/system/xtypes.h>

namespace {

// Returns an empty string on success, otherwise the message the launcher shows.
std::string ExtractStfs(const std::filesystem::path& package, const std::filesystem::path& out_dir) {
  auto device = std::make_unique<rex::filesystem::StfsContainerDevice>("", package);
  if (!device->Initialize()) {
    return "El paquete STFS no se puede leer: el archivo parece dañado o incompleto.";
  }
  auto* root = device->ResolvePath("");
  if (!root) {
    return "El paquete STFS no tiene raíz.";
  }

  constexpr size_t kBufferSize = 4 * 1024 * 1024;  // as ContentManager's ExtractEntry
  auto buffer = std::make_unique<uint8_t[]>(kBufferSize);

  std::queue<rex::filesystem::Entry*> queue;
  queue.push(root);
  while (!queue.empty()) {
    auto* entry = queue.front();
    queue.pop();
    for (auto& child : entry->children()) {
      queue.push(child.get());
    }

    const auto dest = out_dir / rex::to_path(rex::string::utf8_fix_path_separators(entry->path()));
    std::error_code ec;
    if (entry->attributes() & rex::filesystem::kFileAttributeDirectory) {
      std::filesystem::create_directories(dest, ec);
      if (ec) return "No se pudo crear la carpeta " + rex::path_to_utf8(dest);
      continue;
    }

    std::filesystem::create_directories(dest.parent_path(), ec);
    rex::filesystem::File* in_file = nullptr;
    // XSUCCEEDED, not X_STATUS_SUCCESS: that macro names rex::X_STATUS, which this file (global namespace) cannot see.
    const rex::X_STATUS status = entry->Open(rex::filesystem::FileAccess::kFileReadData, &in_file);
    if (!XSUCCEEDED(status) || !in_file) {
      return "No se pudo leer " + entry->path() + " del paquete.";
    }
    auto* out_file = rex::filesystem::OpenFile(dest, "wb");
    if (!out_file) {
      in_file->Destroy();
      return "No se pudo escribir " + rex::path_to_utf8(dest);
    }

    size_t remaining = entry->size();
    size_t offset = 0;
    while (remaining > 0) {
      const size_t to_read = std::min(remaining, kBufferSize);
      size_t bytes_read = 0;
      in_file->ReadSync(std::span<uint8_t>(buffer.get(), to_read), offset, &bytes_read);
      if (bytes_read == 0) break;
      fwrite(buffer.get(), 1, bytes_read, out_file);
      offset += bytes_read;
      remaining -= bytes_read;
    }
    fclose(out_file);
    in_file->Destroy();
    if (remaining != 0) {
      return "El paquete STFS está incompleto (" + entry->path() + ").";
    }
  }
  return {};
}

}  // namespace

// NativeBridge.extractStfs (Kotlin). Returns "" on success, otherwise the error message.
extern "C" JNIEXPORT jstring JNICALL Java_com_sa2_xbla_NativeBridge_extractStfsNative(JNIEnv* env, jclass,
                                                                                    jstring jpackage, jstring joutdir) {
  const char* package = env->GetStringUTFChars(jpackage, nullptr);
  const char* out_dir = env->GetStringUTFChars(joutdir, nullptr);
  std::string error;
  if (package && out_dir) {
    try {
      error = ExtractStfs(package, out_dir);
    } catch (const std::exception& e) {
      error = std::string("Error al extraer el paquete: ") + e.what();
    }
  } else {
    error = "Ruta no válida";
  }
  if (package) env->ReleaseStringUTFChars(jpackage, package);
  if (out_dir) env->ReleaseStringUTFChars(joutdir, out_dir);
  return env->NewStringUTF(error.c_str());
}

#endif  // __ANDROID__
