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

# Size: optimise for size and let the linker drop unused sections.
if(NOT MSVC)
  add_compile_options(-Os -DNDEBUG -ffunction-sections -fdata-sections)
endif()

# TagLib (git submodule at ../native).
# WITH_ZLIB=OFF keeps host zlib out of Kotlin/Native builds; compressed ID3v2
# frames are therefore unsupported for now.
set(BUILD_SHARED_LIBS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTING OFF CACHE BOOL "" FORCE)
set(BUILD_EXAMPLES OFF CACHE BOOL "" FORCE)
set(BUILD_BINDINGS OFF CACHE BOOL "" FORCE)
set(BUILD_TESTS OFF CACHE BOOL "" FORCE)
set(WITH_ZLIB OFF CACHE BOOL "" FORCE)
add_subdirectory(${CMAKE_CURRENT_SOURCE_DIR}/../native taglib EXCLUDE_FROM_ALL)

set(TAGLIB_SRC ${CMAKE_CURRENT_SOURCE_DIR}/../native/taglib)
set(TKMP_INCLUDES
  ${CMAKE_CURRENT_SOURCE_DIR}/include
  ${TAGLIB_SRC} ${TAGLIB_SRC}/toolkit ${TAGLIB_SRC}/mpeg ${TAGLIB_SRC}/ogg
  ${CMAKE_CURRENT_BINARY_DIR}/taglib ${CMAKE_CURRENT_BINARY_DIR}/taglib/taglib)

add_library(tkmp_static STATIC src/tkmp.cpp)
target_include_directories(tkmp_static PRIVATE ${TKMP_INCLUDES})
target_link_libraries(tkmp_static PRIVATE tag)
set_target_properties(tkmp_static PROPERTIES OUTPUT_NAME tkmp)

if(TKMP_JNI)
  if(ANDROID)
    # The NDK ships its own jni.h.
  else()
    find_package(JNI REQUIRED)
  endif()
  add_library(tkmp_jni SHARED jni/tkmp_jni.cpp src/tkmp.cpp)
  target_include_directories(tkmp_jni PRIVATE ${TKMP_INCLUDES} ${JNI_INCLUDE_DIRS})
  target_link_libraries(tkmp_jni PRIVATE tag)
  set_target_properties(tkmp_jni PROPERTIES INTERPROCEDURAL_OPTIMIZATION ON)
  if(APPLE)
    target_link_options(tkmp_jni PRIVATE -Wl,-dead_strip -Wl,-x)
  elseif(NOT MSVC)
    target_link_options(tkmp_jni PRIVATE -Wl,--gc-sections -Wl,--strip-all)
    if(NOT WIN32)
      target_link_libraries(tkmp_jni PRIVATE -static-libstdc++ -static-libgcc)
    endif()
  endif()
endif()
