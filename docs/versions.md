# S├╝r├╝m kilidi (Faz 1 durumu)

Tarih: 2026-12-21. Bu dosya Fujitone'un Faz 1 itibar─▒yla sabitledi─şi s├╝r├╝mleri listeler.
Y├╝kseltmeler bilin├ğli yap─▒l─▒r: `core/go.mod`/`go.sum`, `core/fujitone-core.aar` ve Gradle
dosyalar─▒ birlikte g├╝ncellenir.

## Go ├ğekirde─şi (`core/`)

| Bile┼şen | S├╝r├╝m |
|---|---|
| Go | 1.27.5 |
| `github.com/SyngUp/amcore-hiro-go` | v1.24.0 |
| `github.com/SyngUp/amcore-hiro-go/player` | v1.11.1 (ayr─▒ mod├╝l) |
| `golang.org/x/mobile` (`gomobile`/`gobind`) | v0.0.0-20261210021432-8278c22f72ca |
| Android NDK (bind) | 28.2.13676358 (`ANDROID_NDK_HOME`) |
| `gomobile bind` hedefi | `android/arm64`, `-androidapi 26`, `-javapkg app.fujitone.core`, `-ldflags=-extldflags=-Wl,-z,max-page-size=16384` |

Ba─şlanan AAR: `app/libs/fujitone-core.aar` (10.047.470 bayt, 16 KB sayfa hizal─▒ `libgojni.so`).
Yeniden ├╝retmek i├ğin: `tools/build-core.ps1` (ayr─▒nt─▒: `docs/phase0-findings.md`).

## Android uygulamas─▒ (`:app`)

| Bile┼şen | S├╝r├╝m |
|---|---|
| Gradle wrapper | 8.11.1 |
| Android Gradle Plugin | 8.10.1 (R8 `com.android.tools:r8:8.13.23` override) |
| Kotlin / Compose derleyici eklentisi | 2.4.21 |
| compileSdk / targetSdk / minSdk | 37 / 36 / 26 |
| JDK (derleme) | 17 |
| Compose BOM | 2024.12.01 (+ `foundation:1.10.0`) |
| activity-compose | 1.9.3 |
| lifecycle | 2.8.7 |
| Media3 (`media3-session`, `media3-common`) | 1.11.1 |
| Coil 3 (`coil-compose`, `coil-network-okhttp`) | 3.0.4 |
| JUnit (birim test) | 4.13.2 |
| Uygulama s├╝r├╝m├╝ | 0.1.0 (versionCode 1) |

## Native kaynaklar

- `native/analyzer`, `native/loopmix`, `native/onnxruntime`, `native/third_party/signalsmith-*`
  AutoMix (Faz 8) i├ğin korunur; Faz 1 derlemesine dahil edilmez.
- `native/ffmpeg` (FFmpeg JNI) Faz 1'de kald─▒r─▒ld─▒.
