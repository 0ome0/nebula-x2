// SPDX-License-Identifier: GPL-3.0+
// MatePad fork: on-device screen translation with a small vision-language model (Qwen-VL GGUF)
// through llama.cpp's mtmd. Plain C++ so it can be tested on a desktop host too.
#pragma once

#include <atomic>
#include <cstdint>
#include <string>

namespace qwenvl {

struct Engine;

/** Loads the text model and its vision projector. Returns nullptr and fills [err] on failure. */
Engine* load(const std::string& model_path, const std::string& mmproj_path, int n_threads, std::string& err);

/**
 * Runs one request: [system] prompt, then the user turn with the RGB image ([rgb] is w*h*3 bytes)
 * followed by [user] text. Generates at most [max_tokens]. Sets [err] and returns "" on failure.
 * [cancel] is polled between tokens.
 */
std::string run(Engine* e, const uint8_t* rgb, int w, int h, const std::string& system, const std::string& user,
                int max_tokens, const std::atomic<bool>* cancel, std::string& err);

void unload(Engine* e);

} // namespace qwenvl
