cmake_minimum_required(VERSION 3.16)
project(tkmp LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)
set(CMAKE_CXX_VISIBILITY_PRESET hidden)
set(CMAKE_VISIBILITY_INLINES_HIDDEN ON)
if(NOT CMAKE_BUILD_TYPE)
  set(CMAKE_BUILD_TYPE Release)
endif()

option(TKMP_JNI "Build the JNI shared library" OFF)
option(TKMP_WASM "Build tkmp.wasm (wasi-sdk reactor module, bytes only)" OFF)

# Size: optimise for size and let the linker drop unused sections.
if(NOT MSVC)
  add_compile_options(-Os -DNDEBUG -ffunction-sections -fdata-sections)
endif()

# zlib (git submodule at zlib), vendored so every target behaves the same.
# TagLib only inflates (compressed ID3v2 frames), so the inflate half is enough.
set(ZLIB_DIR ${CMAKE_CURRENT_SOURCE_DIR}/zlib)
add_library(tkmp_zlib STATIC
  ${ZLIB_DIR}/adler32.c ${ZLIB_DIR}/crc32.c ${ZLIB_DIR}/inffast.c
  ${ZLIB_DIR}/inflate.c ${ZLIB_DIR}/inftrees.c ${ZLIB_DIR}/zutil.c)
target_include_directories(tkmp_zlib PUBLIC $<BUILD_INTERFACE:${ZLIB_DIR}>)
set_target_properties(tkmp_zlib PROPERTIES
  OUTPUT_NAME tkmp_z
  ARCHIVE_OUTPUT_DIRECTORY ${CMAKE_CURRENT_BINARY_DIR}/zlib)
add_library(ZLIB::ZLIB ALIAS tkmp_zlib)
# TagLib's install(EXPORT) refuses a dependency that is in no export set. Nothing is installed.
install(TARGETS tkmp_zlib EXPORT tkmp_zlib_targets ARCHIVE DESTINATION lib)
install(EXPORT tkmp_zlib_targets DESTINATION lib/cmake/tkmp)

# TagLib (git submodule at ../native). Its find_package(ZLIB) is satisfied by the
# vendored copy: the cache variables below make CMake's FindZLIB accept them, and the
# ZLIB::ZLIB target above already exists.
set(ZLIB_INCLUDE_DIR ${ZLIB_DIR} CACHE PATH "" FORCE)
set(ZLIB_LIBRARY tkmp_zlib CACHE STRING "" FORCE)
set(ZLIB_LIBRARY_RELEASE tkmp_zlib CACHE STRING "" FORCE)
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(BUILD_BINDINGS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WITH_ZLIB ON CACHE BOOL "" FORCE)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../native taglib EXCLUDE_FROM_ALL)

set(TAGLIB_SRC ${CMAKE_CURRENT_SOURCE_DIR}/../native/taglib)
set(TKMP_INCLUDES
  ${CMAKE_CURRENT_SOURCE_DIR}/include
  ${TAGLIB_SRC} ${TAGLIB_SRC}/toolkit ${TAGLIB_SRC}/mpeg ${TAGLIB_SRC}/ogg
  ${CMAKE_CURRENT_BINARY_DIR}/taglib ${CMAKE_CURRENT_BINARY_DIR}/taglib/taglib)

add_library(tkmp_static STATIC src/tkmp.cpp)
if(WIN32 AND CMAKE_CXX_COMPILER_ID MATCHES "Clang")
  # Kotlin/Native's mingw toolchain: see the file for why.
  target_sources(tkmp_static PRIVATE src/mingw_compat.cpp)
endif()
target_include_directories(tkmp_static PRIVATE ${TKMP_INCLUDES})
target_link_libraries(tkmp_static PRIVATE tag)
set_target_properties(tkmp_static PROPERTIES OUTPUT_NAME tkmp)

if(TKMP_JNI)
  if(ANDROID)
    # The NDK sysroot ships its own jni.h.
  else()
    find_package(JNI REQUIRED)
  endif()
  add_library(tkmp_jni SHARED jni/tkmp_jni.cpp src/tkmp.cpp)
  target_include_directories(tkmp_jni PRIVATE ${TKMP_INCLUDES} ${JNI_INCLUDE_DIRS})
  target_link_libraries(tkmp_jni PRIVATE tag)
  set_target_properties(tkmp_jni PROPERTIES INTERPROCEDURAL_OPTIMIZATION ON)
  if(WIN32)
    # MinGW would name it libtkmp_jni.dll; Gradle and NativeLoader expect tkmp_jni.dll.
    set_target_properties(tkmp_jni PROPERTIES PREFIX "")
  endif()
  if(APPLE)
    target_link_options(tkmp_jni PRIVATE -Wl,-dead_strip -Wl,-x)
  elseif(NOT MSVC)
    target_link_options(tkmp_jni PRIVATE -Wl,--gc-sections -Wl,--strip-all)
    if(MINGW)
      # A plain gcc/MinGW-w64 build (CI's Windows runner): no libstdc++-6.dll / libwinpthread-1.dll.
      target_link_libraries(tkmp_jni PRIVATE -static)
    elseif(NOT WIN32 AND NOT ANDROID) # Android: -DANDROID_STL=c++_static does this
      target_link_libraries(tkmp_jni PRIVATE -static-libstdc++ -static-libgcc)
    endif()
  endif()
endif()

if(TKMP_WASM)
  # A WASI "reactor": no main(), the shim functions are exported and driven from JS.
  # Only byte input works: paths and descriptors need a host file system.
  file(STRINGS ${CMAKE_CURRENT_SOURCE_DIR}/include/tkmp.h TKMP_DECLS REGEX "tkmp_[a-z_]+\\(")
  set(TKMP_EXPORTS malloc free)
  foreach(line IN LISTS TKMP_DECLS)
    if(line MATCHES "(tkmp_[a-z_]+)\\(")
      list(APPEND TKMP_EXPORTS ${CMAKE_MATCH_1})
    endif()
  endforeach()
  list(REMOVE_DUPLICATES TKMP_EXPORTS)
  add_executable(tkmp_wasm src/tkmp.cpp)
  target_include_directories(tkmp_wasm PRIVATE ${TKMP_INCLUDES})
  target_link_libraries(tkmp_wasm PRIVATE tag unwind)
  target_link_options(tkmp_wasm PRIVATE -mexec-model=reactor -Wl,--gc-sections -Wl,--strip-all)
  foreach(sym IN LISTS TKMP_EXPORTS)
    target_link_options(tkmp_wasm PRIVATE -Wl,--export=${sym})
  endforeach()
  set_target_properties(tkmp_wasm PROPERTIES OUTPUT_NAME tkmp SUFFIX .wasm)
endif()
