# taglib-kmp

Reads and writes audio tags and cover art. Kotlin Multiplatform, on [TagLib](https://taglib.org):
Android, JVM (desktop), iOS, macOS, tvOS, watchOS, Linux, Windows, JavaScript and Wasm.

## Supported platforms

| Platform | Targets | Native code | Input |
|---|---|---|---|
| Android (minSdk 24) | `android` | JNI, in the AAR | Path, file descriptor, bytes |
| JVM (desktop, server) | `jvm` (Linux and macOS on x86_64 and aarch64, Windows on x86_64) | JNI, one artifact per platform | Path, bytes |
| Linux | `linuxX64` | Static libraries | Path, file descriptor, bytes |
| Windows | `mingwX64` | Static libraries | Path, bytes |
| iOS | `iosArm64`, `iosSimulatorArm64`, `iosX64` | Static libraries | Path, file descriptor, bytes |
| macOS | `macosArm64` | Static libraries | Path, file descriptor, bytes |
| tvOS | `tvosArm64`, `tvosSimulatorArm64` | Static libraries | Path, file descriptor, bytes |
| watchOS | `watchosDeviceArm64`, `watchosSimulatorArm64` | Static libraries | Path, file descriptor, bytes |
| JavaScript | `js` (Node.js, workers) | WebAssembly, inside the library | Bytes |
| Wasm | `wasmJs` (Node.js, workers) | WebAssembly, inside the library | Bytes |

`linuxArm64`, `watchosArm64` and `wasmWasi` compile but have no binding: `TagLib.isSupported` is
`false` there and opening a file throws `UnsupportedOperationException`.

Not supported: Intel Macs (`macosX64`), `tvosX64`, `watchosX64`, `watchosArm32` and Android NDK
targets.

On JavaScript and Wasm the module is loaded synchronously, which browsers don't allow on the main
thread. Use a web worker there.

## Formats

MP3, FLAC, Ogg (Vorbis, FLAC, Opus, Speex), MP4 (M4A, 3G2), WAV, AIFF, APE, WavPack, Musepack,
TrueAudio, WMA, DSF, DSDIFF, Matroska (MKA, MKV, WebM), Shorten (read only) and tracker modules
(MOD, S3M, XM, IT, a few fields only).

## Implement

Releases are on Maven Central, named `YYYY.MM.DD`. Take the newest from the
[releases](https://github.com/knighthat/taglib-kmp/releases).

In a Kotlin Multiplatform project, once, in the common source set:

```kotlin
kotlin {
    sourceSets {
        commonMain.dependencies {
            implementation("me.knighthat:taglib-kmp:<version>")
        }
    }
}
```

In an Android or a JVM only project, the same line goes in `dependencies { }`.

On the JVM the native libraries of every platform come along. To ship only some of them, leave the
others out:

```kotlin
implementation("me.knighthat:taglib-kmp:<version>") {
    exclude(group = "me.knighthat", module = "taglib-natives-windows-x86_64")
}
```

## Use

Open a file, change it, save it:

```kotlin
AudioFile.open("song.flac").use { file ->
    println("${file.artist} - ${file.title}")
    println(file.properties?.lengthMillis)

    file.title = "New title"
    file.tags[TagKeys.ARTIST] = listOf("First", "Second")   // a key can have several values
    file.pictures.clear()
    file.pictures.add(Picture(coverBytes, "image/jpeg"))

    val rejected = file.save()                              // keys the format can't store
}
```

Changes are kept in memory until `save()`, which writes into the file itself. An `AudioFile` is
not thread-safe.

With bytes instead of a path, which is the only way on JavaScript and Wasm:

```kotlin
val edited: ByteArray = AudioFile.editBytes(data, "song.mp3") {
    title = "New title"
}
```

The file name is optional and only its extension is used. Tracker modules can't be recognised
without it.

On Android, a `content://` URI works through its file descriptor, which stays yours to close:

```kotlin
contentResolver.openFileDescriptor(uri, "rw")?.use { descriptor ->
    AudioFile.open(AudioSource.FileDescriptor(descriptor.fd)).use { file ->
        file.title = "New title"
        file.save()
    }
}
```

## Errors

| Exception | When |
|---|---|
| `FileNotFoundException` | No file at the path |
| `FileAccessDeniedException` | No permission to read, or to write |
| `UnsupportedFormatException` | TagLib doesn't recognise the content |
| `CorruptedFileException` | The extension is known, the content can't be read |
| `TagLibIOException` | Any other problem with the file, the parent of the four above |
| `TagLibException` | The parent of all of them |

A path that is a directory throws `IllegalArgumentException`, and saving a file opened read-only
throws `IllegalStateException`.

## Build

Clone with the submodules, `git clone --recurse-submodules`. Building needs JDK 21 and CMake, and:

| For | Also needs |
|---|---|
| Android | The Android SDK and NDK |
| JavaScript, Wasm | [wasi-sdk](https://github.com/WebAssembly/wasi-sdk) in `build/toolchains/`, or `WASI_SDK_PATH`; Node.js to test |
| Linux, Windows targets | A Linux x86_64 host |
| Apple targets | macOS with Xcode |

## License

[Apache-2.0](LICENSE). The native code includes TagLib, used under the MPL 1.1, and zlib: see
[NOTICE](NOTICE).
