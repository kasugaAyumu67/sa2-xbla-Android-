// Shader preparation on the phone (first start after the install; see android/README.md).
//
// The launcher starts the game with REX_SA2_PREPARE_SCRIPT (a scripted route through the menus and a stage, written in
// the syntax of sa2-nx's input_script) and REX_SA2_PREPARE_DIR (where the progress and the end mark go). The game plays
// the route through the pad hook (sa2_android_pad.cpp), the SDK stores every pipeline and shader it creates on the way,
// and when the route ends the app shuts down normally, so the SDK writes its storage and the driver cache.
#pragma once

namespace sa2::prepare {

// True when this run prepares shaders (both environment variables are set and the script has presses).
bool Active();

// The route has played to its end (every press started and held, plus a settle time).
bool Finished();

// Writes <dir>/prepare.progress (0..100). Called from a watcher thread.
void WriteProgress();

// Writes <dir>/prepare.done. Called on shutdown, after the game has stopped.
void WriteDone();

}  // namespace sa2::prepare
