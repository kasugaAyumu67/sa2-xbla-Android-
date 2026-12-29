# SA2 for Android: libmain.so (SDLActivity loads it and calls SDL_main), built on the ReXGlue SDK that the
# android-sa2 workflow installs (sa2-nx SDK + android/sdk-patches). Not used by the desktop build (sa2-nx's own app/).
#
# Two generated modules go into libmain.so:
#   generated/            the executable: default.xex (sa2_recomp)
#   generated/data_dll/   the stage DLL gd/DLL/xbox 360/Data_DLL.xex (sa2_data_dll), linked in as on the Switch
#                         (sa2-nx app/CMakeLists.txt): the console has no dynamic loading, so the module is partially
#                         linked into one object, its own symbols are made local, and its two entry points are renamed
#                         and registered by src/sa2_android_app.cpp under the name the module registry uses.
cmake_minimum_required(VERSION 3.25)
project(sa2_android LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 23)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

if(NOT ANDROID)
    message(FATAL_ERROR "android/game is the Android build only.")
endif()

# Codegen output (codegen/generated): renut_init.h, the translated game and the registration file.
set(SA2_GEN_DIR "" CACHE PATH "codegen output folder (codegen/generated)")
if(NOT SA2_GEN_DIR OR NOT EXISTS "${SA2_GEN_DIR}/renut_init.h")
    message(FATAL_ERROR "SA2_GEN_DIR must hold the codegen output (renut_init.h): run the codegen first.")
endif()
set(SA2_DLL_GEN_DIR "${SA2_GEN_DIR}/data_dll")
if(NOT EXISTS "${SA2_DLL_GEN_DIR}/renut_init.h")
    message(FATAL_ERROR "No hay código del módulo Data_DLL en ${SA2_DLL_GEN_DIR}: el codegen del segundo módulo falló.")
endif()

# The SDK, installed by the workflow (-Drexglue_DIR=<prefix>/lib/cmake/rexglue).
find_package(rexglue 0.10.0 REQUIRED CONFIG)

file(GLOB SA2_GENERATED_SOURCES CONFIGURE_DEPENDS "${SA2_GEN_DIR}/*.cpp")
list(LENGTH SA2_GENERATED_SOURCES SA2_GENERATED_COUNT)
message(STATUS "SA2: ${SA2_GENERATED_COUNT} generated sources in ${SA2_GEN_DIR}")
if(SA2_GENERATED_COUNT EQUAL 0)
    message(FATAL_ERROR "No generated .cpp files in ${SA2_GEN_DIR}")
endif()

file(GLOB SA2_DLL_SOURCES CONFIGURE_DEPENDS "${SA2_DLL_GEN_DIR}/*.cpp")
list(LENGTH SA2_DLL_SOURCES SA2_DLL_COUNT)
message(STATUS "SA2: ${SA2_DLL_COUNT} generated sources of Data_DLL in ${SA2_DLL_GEN_DIR}")
if(SA2_DLL_COUNT EQUAL 0)
    message(FATAL_ERROR "No generated .cpp files in ${SA2_DLL_GEN_DIR}")
endif()

add_library(sa2_recomp OBJECT ${SA2_GENERATED_SOURCES})
target_include_directories(sa2_recomp PRIVATE "${SA2_GEN_DIR}")
target_link_libraries(sa2_recomp PRIVATE rex::runtime)

# LTO for the translated game code (sa2_recomp) and the module that links it. nx builds its game code with LTO (and
# PGO); on Android it was not, and the game code is the bigger part of the frame (log: "game code" 49%). Off if the
# toolchain cannot do it, so the build keeps working. Release only.
include(CheckIPOSupported)
check_ipo_supported(RESULT sa2_ipo_supported OUTPUT sa2_ipo_message LANGUAGES C CXX)
if(sa2_ipo_supported AND CMAKE_BUILD_TYPE STREQUAL "Release")
    message(STATUS "sa2: LTO on for sa2_recomp and renut")
    set_property(TARGET sa2_recomp PROPERTY INTERPROCEDURAL_OPTIMIZATION TRUE)
else()
    message(STATUS "sa2: LTO off (${sa2_ipo_message})")
endif()
rexglue_apply_target_settings(sa2_recomp)

add_library(sa2_data_dll STATIC ${SA2_DLL_SOURCES})
target_include_directories(sa2_data_dll PRIVATE "${SA2_DLL_GEN_DIR}" "${SA2_GEN_DIR}")
target_link_libraries(sa2_data_dll PRIVATE rex::runtime)
rexglue_apply_target_settings(sa2_data_dll)

# The NDK's own tools (same folder as the clang wrapper): ld.lld for the partial link, llvm-objcopy for the symbols.
get_filename_component(SA2_NDK_BIN "${CMAKE_CXX_COMPILER}" DIRECTORY)
find_program(SA2_LD_LLD NAMES ld.lld PATHS "${SA2_NDK_BIN}" NO_DEFAULT_PATH REQUIRED)
find_program(SA2_OBJCOPY NAMES llvm-objcopy PATHS "${SA2_NDK_BIN}" NO_DEFAULT_PATH REQUIRED)

# One object with the whole stage module. The module is a static library, so the link gets one file, not a list:
# a generator-expression list of objects reaches ld.lld as one ';'-joined argument. --whole-archive keeps every
# object of the module. Like the Switch build (app/CMakeLists.txt), every symbol the module does not export is
# made local: its generated helpers and entry points (__savegprlr_N, __restgprlr_N, __imp__xstart...) have the same
# names as the executable's, and here they are global (not hidden: the Switch build relies on hidden visibility).
# The two entry points keep global binding under their original names, and only then are they renamed (two
# objcopy steps: the order in which one objcopy applies keep and rename is not something this relies on).
# sa2_android_app.cpp registers them under the renamed names.
set(SA2_DLL_OBJECT "${CMAKE_CURRENT_BINARY_DIR}/renut_Data_DLL_linked.o")
add_custom_command(OUTPUT "${SA2_DLL_OBJECT}"
    COMMAND "${SA2_LD_LLD}" -r --whole-archive "$<TARGET_FILE:sa2_data_dll>" --no-whole-archive -o "${SA2_DLL_OBJECT}.tmp"
    COMMAND "${SA2_OBJCOPY}" --localize-hidden
            --keep-global-symbol=ReXModule_Register
            --keep-global-symbol=ReXModule_GetImageInfo
            "${SA2_DLL_OBJECT}.tmp" "${SA2_DLL_OBJECT}.tmp2"
    COMMAND "${SA2_OBJCOPY}"
            --redefine-sym ReXModule_Register=ReXModule_Register_renut_Data_DLL
            --redefine-sym ReXModule_GetImageInfo=ReXModule_GetImageInfo_renut_Data_DLL
            "${SA2_DLL_OBJECT}.tmp2" "${SA2_DLL_OBJECT}"
    DEPENDS sa2_data_dll
    COMMENT "Linking the Data_DLL module into libmain.so"
    VERBATIM)
set_source_files_properties("${SA2_DLL_OBJECT}" PROPERTIES EXTERNAL_OBJECT TRUE GENERATED TRUE)

# Source files: sa2_android_app.cpp (entry, module registration), sa2_android_pad.cpp (touch hook),
# sa2_android_install.cpp (STFS package extraction for the launcher).
# SDLActivity loads libmain.so and calls SDL_main in it (rexglue_configure_target adds the SDK's entry point).
add_library(renut SHARED src/sa2_android_app.cpp src/sa2_android_pad.cpp src/sa2_android_install.cpp
    src/sa2_android_dlc.cpp "${SA2_DLL_OBJECT}")
set_target_properties(renut PROPERTIES OUTPUT_NAME main)
# The generated sources include their header as "generated/renut_init.h", so the folder above SA2_GEN_DIR is searched too.
get_filename_component(SA2_GEN_PARENT "${SA2_GEN_DIR}/.." ABSOLUTE)
target_include_directories(renut PRIVATE "${SA2_GEN_DIR}" "${SA2_GEN_PARENT}")
# The app registered with REX_DEFINE_APP(renut, ...) in src/sa2_android_app.cpp: the SDK entry point runs it by this name.
target_compile_definitions(renut PRIVATE REX_APP_IDENTIFIER=\"renut\")
target_link_libraries(renut PRIVATE sa2_recomp rex::runtime)
if(sa2_ipo_supported AND CMAKE_BUILD_TYPE STREQUAL "Release")
    set_property(TARGET renut PROPERTY INTERPROCEDURAL_OPTIMIZATION TRUE)
endif()
rexglue_configure_target(renut GPU_PLUGINS xenos)
target_link_libraries(renut PRIVATE log android)
