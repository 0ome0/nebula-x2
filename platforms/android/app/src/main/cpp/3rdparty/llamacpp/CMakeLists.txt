# SPDX-License-Identifier: GPL-3.0+
# MatePad fork: llama.cpp (MIT) for the on-device screen translator, fetched at configure time
# from a pinned release tag and linked statically into libqwenvl.so. Only the libraries are
# built (llama, ggml, mtmd); none of the tools, servers, tests or network code.
include(FetchContent)

# The emulator builds with exceptions/RTTI off; llama.cpp needs both (it reports bad model files
# by throwing). These come after the inherited flags, so they win for this subtree only.
add_compile_options($<$<COMPILE_LANGUAGE:CXX>:-fexceptions> $<$<COMPILE_LANGUAGE:CXX>:-frtti>)

set(LLAMACPP_PIN "b13156" CACHE STRING "llama.cpp release tag")

set(BUILD_SHARED_LIBS OFF)
set(LLAMA_BUILD_COMMON OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_TOOLS OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_SERVER OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_APP OFF CACHE BOOL "" FORCE)
set(LLAMA_BUILD_MTMD ON CACHE BOOL "" FORCE)
set(LLAMA_OPENSSL OFF CACHE BOOL "" FORCE)
set(LLAMA_SUBPROCESS OFF CACHE BOOL "" FORCE)
set(LLAMA_ALL_WARNINGS OFF CACHE BOOL "" FORCE)
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
set(GGML_OPENMP OFF CACHE BOOL "" FORCE)
set(GGML_NATIVE OFF CACHE BOOL "" FORCE)
set(GGML_LLAMAFILE ON CACHE BOOL "" FORCE)
# Kirin/Cortex-A76-class and newer cores: dot-product int8 is the big win for Q4 models.
if(ANDROID)
	set(GGML_CPU_ARM_ARCH "armv8.2-a+dotprod" CACHE STRING "" FORCE)
endif()

FetchContent_Declare(llamacpp_src
	GIT_REPOSITORY https://github.com/ggml-org/llama.cpp.git
	GIT_TAG        ${LLAMACPP_PIN}
	GIT_SHALLOW    TRUE
	# ggml declares ASM (only its Metal backend uses it); enabling ASM inside this deep
	# subproject breaks the Android generate step, so drop it from ggml's project() line.
	PATCH_COMMAND  ${CMAKE_COMMAND} -P ${CMAKE_CURRENT_LIST_DIR}/no_asm.cmake
	EXCLUDE_FROM_ALL
)
FetchContent_MakeAvailable(llamacpp_src)
