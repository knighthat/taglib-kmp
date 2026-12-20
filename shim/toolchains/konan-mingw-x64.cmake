# Cross-builds the static libraries for Kotlin/Native's mingwX64 target on a Linux x64 host.
# Kotlin/Native compiles for mingw with its bundled clang and the msys2 sysroot (headers,
# libstdc++ and the C runtime); this file uses the same pair. Pass both directories through
# the environment, since CMake's try-compile projects do not see -D cache variables set
# outside this file:
#   KONAN_LLVM_DIR=~/.konan/dependencies/llvm-21-x86_64-linux-essentials-116
#   KONAN_MINGW_DIR=~/.konan/dependencies/msys2-mingw-w64-x86_64-2
if(NOT DEFINED ENV{KONAN_LLVM_DIR} OR NOT DEFINED ENV{KONAN_MINGW_DIR})
  message(FATAL_ERROR "KONAN_LLVM_DIR and KONAN_MINGW_DIR must be set")
endif()
set(_llvm $ENV{KONAN_LLVM_DIR})
set(_sys $ENV{KONAN_MINGW_DIR})

set(CMAKE_SYSTEM_NAME Windows)
set(CMAKE_SYSTEM_PROCESSOR x86_64)
set(CMAKE_C_COMPILER ${_llvm}/bin/clang)
set(CMAKE_CXX_COMPILER ${_llvm}/bin/clang++)
set(CMAKE_C_COMPILER_TARGET x86_64-w64-mingw32)
set(CMAKE_CXX_COMPILER_TARGET x86_64-w64-mingw32)
set(CMAKE_AR ${_llvm}/bin/llvm-ar CACHE FILEPATH "")
# llvm-ar writes the symbol table itself and the bundle has no llvm-ranlib.
set(CMAKE_RANLIB /bin/true CACHE FILEPATH "")

set(_c "-isystem ${_sys}/x86_64-w64-mingw32/include")
set(CMAKE_C_FLAGS_INIT "--sysroot=${_sys} ${_c}")
# libstdc++ headers must come first: they #include_next the C headers listed after them.
set(CMAKE_CXX_FLAGS_INIT
  "--sysroot=${_sys} -isystem ${_sys}/include/c++/9.2.0 -isystem ${_sys}/include/c++/9.2.0/x86_64-w64-mingw32 ${_c}")
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
