# SA2 for Android: libmain.so (SDLActivity loads it and calls SDL_main), built on the ReXGlue SDK that the
# android-sa2 workflow installs (sa2-nx SDK + android/sdk-patches). Not used by the desktop build (sa2-nx's own app/).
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

# The SDK, installed by the workflow (-Drexglue_DIR=<prefix>/lib/cmake/rexglue).
find_package(rexglue 0.10.0 REQUIRED CONFIG)

file(GLOB SA2_GENERATED_SOURCES CONFIGURE_DEPENDS "${SA2_GEN_DIR}/*.cpp")
list(LENGTH SA2_GENERATED_SOURCES SA2_GENERATED_COUNT)
message(STATUS "SA2: ${SA2_GENERATED_COUNT} generated sources in ${SA2_GEN_DIR}")
if(SA2_GENERATED_COUNT EQUAL 0)
    message(FATAL_ERROR "No generated .cpp files in ${SA2_GEN_DIR}")
endif()

add_library(sa2_recomp OBJECT ${SA2_GENERATED_SOURCES})
target_include_directories(sa2_recomp PRIVATE "${SA2_GEN_DIR}")
target_link_libraries(sa2_recomp PRIVATE rex::runtime)
rexglue_apply_target_settings(sa2_recomp)

# SDLActivity loads libmain.so and calls SDL_main in it (rexglue_configure_target adds the SDK's entry point).
add_library(renut SHARED src/sa2_android_app.cpp)
set_target_properties(renut PROPERTIES OUTPUT_NAME main)
target_include_directories(renut PRIVATE "${SA2_GEN_DIR}")
target_link_libraries(renut PRIVATE sa2_recomp rex::runtime)
rexglue_configure_target(renut GPU_PLUGINS xenos)
target_link_libraries(renut PRIVATE log android)
