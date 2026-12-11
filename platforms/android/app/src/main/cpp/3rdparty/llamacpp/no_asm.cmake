# Run in the llama.cpp source dir by FetchContent's PATCH_COMMAND.
file(READ "ggml/CMakeLists.txt" _txt)
string(REPLACE "project(\"ggml\" C CXX ASM)" "project(\"ggml\" C CXX)" _txt "${_txt}")
file(WRITE "ggml/CMakeLists.txt" "${_txt}")
