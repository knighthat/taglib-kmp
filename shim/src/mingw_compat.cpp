// std::call_once support for Kotlin/Native's mingwX64 toolchain.
//
// Kotlin/Native compiles for mingw with clang against the msys2 sysroot's gcc 9 libstdc++
// headers. <mutex> declares std::__once_callable and std::__once_call as thread-local
// variables and calls __once_proxy, expecting libstdc++ to define them, but the bundled
// libstdc++.a does not. TagLib uses std::call_once (MP4 item factory), so define them here.
#include <mutex>

namespace std {
__thread void *__once_callable;
__thread void (*__once_call)();
}  // namespace std

extern "C" void __once_proxy() { std::__once_call(); }
