<div align="center">
  <p>
    <img src="icon/icon.png" width="56" height="56" align="center" alt="ViviMusic" />
    &nbsp;&nbsp;
    <strong>VIVI MUSIC</strong>
  </p>

  <h1>TubeX</h1>
  <p>
    Fast, standalone YouTube audio stream extraction library built for
    <a href="https://github.com/vivizzz007/vivi-music"><b>ViviMusic</b></a>.
    Handles multi-client resolution, signature &amp; throttle decryption via
    <a href="https://github.com/ViviMusicGroup/vivi-playerx"><b>vivi-playerx</b></a>,
    and on-device BotGuard PoTokens — with zero external extractor dependencies.
  </p>

  <p>
    <a href="https://github.com/ViviMusicGroup/tube/tags">
      <img src="https://img.shields.io/github/v/tag/ViviMusicGroup/tube?style=for-the-badge&label=latest&color=5669bd&labelColor=152671" alt="Latest Tag" />
    </a>
    <a href="https://jitpack.io/#ViviMusicGroup/tube">
      <img src="https://img.shields.io/jitpack/version/com.github.ViviMusicGroup/tube?style=for-the-badge&color=22c55e&labelColor=152671" alt="JitPack" />
    </a>
    <a href="LICENSE">
      <img src="https://img.shields.io/badge/License-GPL--3.0-blue?style=for-the-badge&color=afbeff&labelColor=152671" alt="GPL-3.0" />
    </a>
  </p>
</div>

---

## Features
- Multi-client stream resolution (`VISIONOS`, `ANDROID_VR`, `IOS`, `WEB_REMIX`, `TVHTML5`)
- YouTube Premium 256kbps (`itag 141`) support when authenticated
- Signature & `n`-parameter deobfuscation powered by [`vivi-playerx`](https://github.com/ViviMusicGroup/vivi-playerx)
- On-device BotGuard PoToken generation
- Proxy, IPv4/IPv6, and per-track client failure fallback

## Installation

```kotlin
// settings.gradle.kts
repositories {
    maven { url = uri("https://jitpack.io") }
}

// build.gradle.kts
dependencies {
    implementation("com.github.ViviMusicGroup:tube:v1.0.3")
}
```

## Quick Usage

```kotlin
TubeX.initialize(context)

val result = TubeX.resolveStream(
    videoId = "VIDEO_ID",
    quality = StreamQuality.AUTO,
    connectivityManager = connectivityManager,
)
```

## License
Licensed under [GPL-3.0](LICENSE).
