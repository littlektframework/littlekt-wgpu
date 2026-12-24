# littlekt-wgpu

[wgpu](https://github.com/gfx-rs/wgpu) for Kotlin on the JVM: prebuilt native libraries and generated bindings of its
C API. [LittleKt](https://github.com/littlektframework/littlekt) uses it for desktop.

```kotlin
implementation("com.littlekt:wgpu:31.0.1.0")
```

Requires Java 25 and the JVM argument `--enable-native-access=ALL-UNNAMED`. The jar has the libraries for x64 and ARM64
Windows, macOS and Linux (glibc 2.28 or later).

The version is the wgpu version followed by our own revision.

## Usage

```kotlin
LibraryLoader.load()
memoryScope {
    val instance = wgpuCreateInstance(WGPUInstanceDescriptor.allocate(this))
}
```

- Functions, structs & constants have the names they have in `webgpu.h` and `wgpu.h`.
- Set `mode` of callback infos, usually to `WGPUCallbackMode_AllowSpontaneous`, or the callback isn't called.
- `-Dlittlekt.wgpu.library=<path>` loads another build of the library.

## Building

Needs Rust, libclang, [uv](https://docs.astral.sh/uv/) and a JDK 25.

```bash
cargo build --locked --release -p wgpu-packer-ffi --target x86_64-pc-windows-msvc
./scripts/stage-native.sh x86_64-pc-windows-msvc
uv run --no-project --with libclang==18.1.1 bindings/generator/generate.py
./gradlew :wgpu:test
./gradlew :wgpu:publishToMavenLocal
```

## Updating wgpu

The `update` workflow looks for a new [wgpu-packer](https://github.com/Graphiks-org/wgpu-packer) or wgpu release every
day and opens a pull request with the bindings generated again. It opens an issue when it can't. Major wgpu releases
usually need changes in `ffi/` before they build.

## Releasing

1. Merge the update, or raise `revision` in `gradle.properties` for a change of our own.
2. Push the tag `v<version>`, such as `v31.0.1.0`. The `build` workflow builds & tests every platform, publishes to
   Maven Central and creates the GitHub release.

Set the repository variable `AUTO_RELEASE` to `true` to release every new version on `master` without a tag.

Needs the secrets `OSSRH_GPG_SECRET_KEY`, `OSSRH_GPG_SECRET_KEY_PASSWORD`, `SONATYPE_USERNAME` and `SONATYPE_PASSWORD`.

## Credits

A fork of [wgpu-packer](https://github.com/Graphiks-org/wgpu-packer), which has the C API on top of wgpu in `ffi/`.
See [LICENSE](LICENSE).
