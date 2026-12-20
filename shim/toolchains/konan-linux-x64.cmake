# Builds with Kotlin/Native's bundled gcc so the static libraries link against the
# glibc 2.19 sysroot Kotlin/Native uses. Pass the directory through the environment:
# CMake's try-compile projects do not see -D cache variables set outside this file.
#   KONAN_GCC_DIR=~/.konan/dependencies/x86_64-unknown-linux-gnu-gcc-8.3.0-glibc-2.19-kernel-4.9-2
if(NOT DEFINED ENV{KONAN_GCC_DIR})
  message(FATAL_ERROR "KONAN_GCC_DIR is not set")
endif()
set(_g $ENV{KONAN_GCC_DIR})
set(CMAKE_SYSTEM_NAME Linux)
set(CMAKE_SYSTEM_PROCESSOR x86_64)
set(CMAKE_C_COMPILER   ${_g}/bin/x86_64-unknown-linux-gnu-gcc)
set(CMAKE_CXX_COMPILER ${_g}/bin/x86_64-unknown-linux-gnu-g++)
set(CMAKE_AR     ${_g}/bin/x86_64-unknown-linux-gnu-ar CACHE FILEPATH "")
set(CMAKE_RANLIB ${_g}/bin/x86_64-unknown-linux-gnu-ranlib CACHE FILEPATH "")
set(CMAKE_TRY_COMPILE_TARGET_TYPE STATIC_LIBRARY)
