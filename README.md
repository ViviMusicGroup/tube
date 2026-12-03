<div align="center">
  <img src="icon/icon.png" width="96" height="96" alt="TubeX" />
  <h1>TubeX</h1>
  <p>
    Fast, standalone YouTube audio stream extraction library built for
    <a href="https://github.com/vivizzz007/vivi-music"><b>vivi-music</b></a>.
    Handles multi-client resolution, built-in EJS AST signature &amp; throttle decryption,
    bounded range chunking, and on-device BotGuard PoTokens — with zero external extractor dependencies.
  </p>

  <p>
    <a href="https://github.com/ViviMusicGroup/tube/tree/main">
      <img src="https://img.shields.io/badge/stable%20(main)-v1.1.14-22c55e?style=for-the-badge&labelColor=152671" alt="Stable (main)" />
    </a>
    <a href="https://github.com/ViviMusicGroup/tube/tree/beta">
      <img src="https://img.shields.io/badge/beta-v1.1.15--beta3-f59e0b?style=for-the-badge&labelColor=152671" alt="Beta" />
    </a>
    <a href="https://jitpack.io/#ViviMusicGroup/tube">
      <img src="https://img.shields.io/jitpack/version/com.github.ViviMusicGroup/tube?style=for-the-badge&color=5669bd&labelColor=152671" alt="JitPack" />
    </a>
    <a href="LICENSE">
      <img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=for-the-badge&color=afbeff&labelColor=152671" alt="GPL-3.0" />
    </a>
  </p>
</div>

---

## Features
- Multi-client stream resolution (`WEB_REMIX`, `TVHTML5_SIMPLY`, `TVHTML5`, `IOS`, `ANDROID_VR`, `VISIONOS`)
- YouTube Premium 256kbps (`itag 141`) support when authenticated
- Built-in EJS AST signature & `n`-parameter deobfuscation
- On-device BotGuard PoToken generation & bounded range streaming
- Proxy, IPv4/IPv6, and per-track client fallback

## Installation

```kotlin
// settings.gradle.kts
repositories {
    maven { url = uri("https://jitpack.io") }
}

// build.gradle.kts
dependencies {
    // Stable (main branch)
    implementation("com.github.ViviMusicGroup:tube:v1.1.14")

    // Beta (beta branch)
    // implementation("com.github.ViviMusicGroup:tube:v1.1.15-beta3")
}
```

## Quick Usage

```kotlin
// Auto-initialized via ContentProvider (manual TubeX.initialize(context) is optional)
val result = TubeX.resolveStream(
    videoId = "VIDEO_ID",
    quality = StreamQuality.AUTO,
    connectivityManager = connectivityManager,
)
```

## License
Licensed under [GPL-3.0](LICENSE).
