# Faz 0 — Doğrulama Bulguları

Tarih: 2026-12-21
Kapsam: `fujitone-plan.md` (v2) §5, deneyler 0.1–0.8
Makine: Windows (PowerShell 5.1), Go 1.27.5, JDK 17.0.20.101 + JDK 21 kurulu, Android SDK `C:\Android\Sdk` (platform 37, build-tools 35–37, NDK 27.0.12077973 / 28.2.13676358, CMake 3.22.1), `gh` hesabı `ggottes`, bağlı cihaz/AVD yok.

## Özet

| # | Deney | Durum | Kanıt / not |
|---|---|---|---|
| 0.1 | BitChord çatalı ilk derleme (`:app:assembleDevDebug`) | ✅ Geçti | `BUILD SUCCESSFUL in 23m 8s`, 92 görev; 4 APK (arm64-v8a, armeabi-v7a, x86_64, universal) |
| 0.2 | `amcore-hiro-go` → `gomobile bind` (android/arm64) | ✅ Geçti | `app/libs/fujitone-core.aar` 7.073.767 bayt (+ `fujitone-core-sources.jar` 9.235); 16 KB hizalama NDK 28 + ldflags ile sağlandı; `player` modülü de bağlanıyor; **cihazda `libgojni.so` yüklendi, JNI çağrıları çalıştı** |
| 0.3 | Kotlin→Go→Kotlin canlı dilim (giriş + PCM) | 🟡 Kısmen | Cihaz bağlandı (Nothing A059, Android 17/SDK 37, arm64-v8a). Go köprüsü cihazda doğrulandı (3/3 smoke testi). Apple girişi + `stream.resolve`/`pcm.open` henüz yok; canlı giriş için hesabı kullanıcı telefona girecek |
| 0.4 | Çalma yolu birleşim noktası | ✅ Statik karar | Öneri: **Yol A** (`GoPcmPlayer` + `StableSessionPlayer`); çalışma zamanı prototipi Faz 1'de |
| 0.5 | Apple TTML `l=en` örneği | ⛔ Canlı engelli / ✅ statik | `amcore/lyrics` çözümleyicisi ve `player.Lyrics()` hazır; `docs/samples/` boş (hesap gerekli) |
| 0.6 | 2FA / oturum / hata kodları | ⚠ Statik tablo hazır | Hata eşlemesi `core/fujitone/core.go` içinde; canlı 2FA akışı hesap gerektiriyor |
| 0.7 | BitChord oturum/erişim modeli | ✅ Geçti | Giriş kapısı envanteri aşağıda |
| 0.8 | Kaynak kod taraması | ✅ Geçti | Taslak: `docs/source-refactor.md` |

---

## 0.1 BitChord çatalı ilk derleme

Komut (PowerShell'de `-P...` argümanı **tırnaklı** olmalı, aksi halde PowerShell bunu görev adı sanıp hata verir):

```powershell
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-17.0.20.101-hotspot"
$env:ANDROID_HOME = "C:\Android\Sdk"
.\gradlew.bat :app:assembleDevDebug "-Pbitchord.bundleWear=false" --console=plain
```

Sonuç: `BUILD SUCCESSFUL in 23m 8s` (92 actionable tasks: 92 executed). İlk derleme; Gradle 8.11.1 dağıtımı indi, CMake `FetchContent` ile Oboe 1.11.0 ve libusb 1.0.27 kaynaklarını `app/.cxx/...` altına indirdi.

### Gerçekleşen araç zinciri (plandan farklar dahil)

| Bileşen | Planda yazan | Gerçekleşen |
|---|---|---|
| Gradle | (belirtilmemiş) | Wrapper **8.11.1**; Kotlin 2.4.21 "Gradle 8.11.1 deprecated" uyarısı veriyor (Kotlin 2.5.0'da asgari 8.14.4 olacak). Bastırmak için `kotlin.suppressGradlePluginWarnings=DeprecatedGradleVersionWarning` veya wrapper yükseltmesi. |
| Kotlin | 2.3 | **2.4.21** (Compose derleyici eklentisi de 2.4.21) |
| org.jetbrains.compose | — | **1.10.3** |
| AGP | 8.10.1 | 8.10.1 (R8 **8.13.23** kök `build.gradle.kts` içinde `classpath` ile override edilmiş) |
| JDK | 21 | Bu derlemede **JDK 17** kullanıldı (`JAVA_HOME`); JDK 21 de kurulu, ayrıca denenmedi |
| SDK | compileSdk 37 / target 36 / minSdk 26 | Aynı |
| NDK / CMake | — | AGP varsayılanı **NDK 27.0.12077973** + CMake 3.22.1 |
| Sürüm kataloğu | `libs.versions.toml` yoksa eklenecek | `gradle/libs.versions.toml` **yok**; sürümler kök `build.gradle.kts` içinde |
| Modüller | `app`, `shared`, `sharedUi` (+ `tv`, `wearos`) | `:app`, `:shared`, `:sharedUi` derlendi (`:shared:compileDebugKotlinAndroid`, `:sharedUi:compileDebugKotlinAndroid`). `:tv` ve `:wearos` derlenmedi (`bundleWear=false`). KMP JVM/desktop hedefleri bu Windows derlemesinde çalışmadı; `shared/src/jvmSharedMain` kaynakları Android varyantına dahil mi belirsiz — Faz 1'de netleştirilmeli. |

Derleme uyarıları hata değil: `PlaybackService.kt` (Media3 `UnstableApi`/deprecated üyeler), `PrecisionAudioSink.kt` (`setPreferredBufferSizeOverride` deprecated), `UsbDirectTransport.kt` (dönüş tipi belirsizliği), `AutomixModels.kt:250` (gereksiz Elvis), `MainViewModel.kt:1674` (FlowPreview); CMake `CXX5304` (platform 37 dizin adı tutarsızlığı) — hepsi zararsız uyarı.

### Üretilen APK'lar (`app/build/outputs/apk/dev/debug/`)

| APK | Boyut (bayt) |
|---|---|
| `app-dev-arm64-v8a-debug.apk` | 102.622.574 |
| `app-dev-armeabi-v7a-debug.apk` | 95.873.088 |
| `app-dev-x86_64-debug.apk` | 105.103.455 |
| `app-dev-universal-debug.apk` | 143.690.149 |

Her ABI bölmesi kendi CMake derlemesini yaptı (`configureCMakeDebug[arm64-v8a|armeabi-v7a|x86_64]`, ayrıca `buildCMakeDebug[...]`). arm64-v8a `lib/` içeriği:

- `libbitchord_analysis.so` 521.336
- `libbitchord_dsd.so` 320.080
- `libbitchord_dst.so` 12.640
- `libbitchord_exclusive.so` 588.928 (Oboe 1.11.0)
- `libbitchord_loopmix.so` 472.232
- `libbitchord_usb.so` 351.384 (libusb 1.0.27)
- `libonnxruntime.so` 13.599.072 + `libonnxruntime4j_jni.so` 83.224
- `libffmpegJNI.so` 2.106.008 (Faz 1'de kaldırılacak)
- `libquickjs.so` 787.936 (Faz 1'de kaldırılacak)
- `libandroidx.graphics.path.so`, `libconscrypt_jni.so`, `libspake2.so`

Assets: ONNX modelleri APK'da **yok** (ilk kullanımda indirilecek; `AutomixModels` mekanizması çalışıyor), ancak `sharedUi` Compose resources içinde 21 dil (`values-de`, `values-tr`, …) ve `vazirmatn_regular.ttf`, `spotify_logo.webp`, `ic_google_g.xml`, `ic_logo.xml` duruyor → Faz 1 silme listesi.

---

## 0.2 Go köprüsü (`gomobile bind`)

- `core/go.mod`: modül `github.com/fujitone/fujitone/core`, `go 1.27.5`; `github.com/SyngUp/amcore-hiro-go v1.24.0`, `github.com/SyngUp/amcore-hiro-go/player v1.11.1`, `golang.org/x/mobile v0.0.0-20261210021432-8278c22f72ca`. `go.sum` üretildi.
- `gomobile.exe`, `gobind.exe` aynı x/mobile commit'inden kurulu (`C:\Users\GEISSELGOTTES\go\bin`), `gomobile init` çıkış kodu 0.
- `go build ./...`, `go vet ./...` temiz; `go test ./...` → "no test files" (Faz 1 CI'ında birim testleri eklenmeli).

### Düzeltilen kaynak hataları

1. `github.com/SyngUp/amcore-hiro-go/browse` diye bir paket yok → gerçek yol `ampapi/browse` (`New(api)`, `ListenNow`, `Search`, `Charts`). Katalog `amsdk.Data` üzerinden: `cl.Data(ctx)` → `data.Home(ctx, browse.ListenNowOptions{})`, `data.Catalog().Search(ctx, term, browse.SearchOptions{})`.
2. `gobind` **değer olarak struct döndürmeyi desteklemiyor**: `gen.go:isSupported` yalnız temel tipler, `[]byte`, işaretçi (named struct) ve arayüzlere izin veriyor. `Result` değer dönüşü metodları sessizce atlıyor (üretilen Java'ya `// skipped method ...` yorumu düşüyor, derleme kırılmıyor). Tüm `Result` dönüşleri `*Result` yapıldı; `New(stateDir) (*Core, error)` desteklenen kurucu biçimi.
3. Kullanılmayan `fmt`/stub importları ve tanımsız `CodeAccounts` sabiti düzeltildi; stub `Home` gerçek uygulamayla değiştirildi.

### Bind sonuçları

| Deneme | Komut özeti | Sonuç |
|---|---|---|
| 1 | NDK 27.0.12077973, ek bayrak yok | AAR 6.767.921 bayt, `libgojni.so` 18.129.640 bayt, `LOAD ... Align 0x1000` → **4 KB sayfa: Android 15+ 16 KB cihazlarda yüklenmez** |
| 2 | `ANDROID_NDK_HOME=...\ndk\28.2.13676358`, `-ldflags=-extldflags=-Wl,-z,max-page-size=16384` | İlk bağlama AAR **7.071.275 bayt** (`SignOut` düzeltmesinden sonra 7.073.767), `LOAD ... Align 0x4000` → **16 KB uyumlu**, 45 sn (önbellekli; sonraki bağlamalar 24 sn) |

Kullanılan komut (Faz 1 `tools/build-core.ps1` bunu çağırmalı):

```powershell
$env:ANDROID_HOME = "C:\Android\Sdk"
$env:ANDROID_NDK_HOME = "C:\Android\Sdk\ndk\28.2.13676358"
cd core
gomobile bind -target=android/arm64 -androidapi 26 -javapkg app.fujitone.core `
  "-ldflags=-extldflags=-Wl,-z,max-page-size=16384" `
  -o ..\app\libs\fujitone-core.aar ./fujitone
```

Üretilen Java yüzeyi (`app.fujitone.core.fujitone`):

- `Core`: `accounts()`, `startLogin(user, pass)`, `submitTwoFactor(loginId, code)`, `cancelLogin(loginId)`, `signOut(accountId, force)`, `setDefaultAccount(accountId)`, `signedIn()`, `home(accountId)`, `search(accountId, term)`, `close()` — hepsi `*Result` / `boolean` / `void`.
- `Result`: `getOK()`, `getData()` (JSON), `getError()` → `Error{code, message, detail}`.
- `Fujitone`: `Code*` sabitleri + `new_(String) throws Exception`.

### `player` modülü bağlanabilirlik testi

`core/playerprobe` paketi `player.New(nil)` çağıran bir `CompileAndLink() bool` dışa açar (çalıştırılmaz, yalnız bağlama kanıtı):

- `GOOS=android GOARCH=arm64 CGO_ENABLED=1 go build ./playerprobe` (NDK 27 clang) → **23 sn, başarılı** (mygo, purego, go-aac, simd zinciri dahil).
- `gomobile bind ... ./playerprobe` → **64 sn**, `playerprobe.aar` 8.315.994 bayt, `libgojni.so` üretildi.

Sonuç: **`c-shared` + elle JNI yedek yoluna gerek yok.** Go `player` paketiyle çözme (+ gerekirse `amsdk.Session.Resolve`) android/arm64 için derlenip bağlanıyor. Not: `player/audio` paketinde Android çıkış arka ucu yok (`output_other.go` → `errUnsupported`); Go yalnız çözer/akıtır, PCM çıkışı Kotlin/AudioTrack/Oboe tarafında olur (0.4 kararını destekler).

### Cihazda çalışma zamanı doğrulaması (0.2 + 0.3 kısmi)

Cihaz: **Nothing A059** (kod adı `Asteroids`), Android 17 / SDK 37, arm64-v8a, 1080×2392, 420 dpi, sayfa boyutu 4 KB, seri `001491559000552`. `adb devices` başta `unauthorized` gösterdi; telefonda "USB hata ayıklamaya izin ver" onayı kabul edilince `device` oldu.

Deney koşumu: `core-smoke/` modülü (yalnız `app/libs/fujitone-core.aar` + androidx test). `fujitone-core.aar` hedef APK'ya `implementation(files(...))` ile girer (test APK'sına konunca `libgojni.so` yüklenemiyor: `dlopen failed: library "libgojni.so" not found` — native kütüphane dizini hedef APK'dan gelir).

```
gradlew :core-smoke:connectedDebugAndroidTest
```
Sonuç: **3/3 geçti** (A059 - 17, 18 sn):
- `nativeLibraryLoadsAndStartsWithNoAccount` — `SignedIn()=false`, `accounts()` → `ok=true`, `data="[]"`.
- `catalogCallsWithoutAccountReturnTypedError` — `home("")` ve `search("", "beatles")` → `ok=false`, `code="no_account"`, kullanıcı mesajı dolu.
- `signOutWithoutAccountsIsANoOp` — `signOut("", false)` → `ok=true`. (İlk çalıştırmada bu test kırıldı: hesap yokken `signOut` `accounts` hatası dönüyordu; `SignOut` düzeltildi, AAR yeniden bağlandı, test geçti.)

Host birim testleri: `core/fujitone/core_test.go` (5 test: açılışta oturumsuz durum, `SignOut` no-op, oturumsuz `Home`/`Search` hata kodu, boş arama, kapalı `Core`, eksik dizin) → `go test ./fujitone` **ok (0,98 sn)**.

Not: Aynı testi `:app:connectedDevDebugAndroidTest` ile çalıştırmak mümkün olmadı — BitChord uygulaması açılışta `BitChordApplication` → `LanConnect.init(this)` ile Ktor CIO sunucusunu sabit portta başlatıyor ve bu cihazda `java.net.BindException: Address already in use` ile testler başlamadan çöküyor (`com.music.bitchord` süreçleri durdurulsa da). Go köprüsüyle ilgisiz bu davranış; bu yüzden bağımsız `core-smoke` modülü kullanıldı.

---

## 0.3 Canlı dikey dilim (kısmen yapıldı)

Cihaz bağlı ve yetkili (bkz. 0.2). Canlı Apple girişi için hesap bilgileri kullanıcı tarafından telefonun giriş ekranına girilecek; hiçbir şifre/2FA kodu istenmez, yazılmaz veya loglanmaz.

Go tarafında hazır olanlar (`core/fujitone/`):

- `New(stateDir)` → `accounts/` ve `cache/` dizinlerini kurar.
- `Accounts()`, `SignedIn()`, `StartLogin()`, `SubmitTwoFactor()`, `CancelLogin()`, `SignOut()`, `SetDefaultAccount()`.
- `Home(accountID)` → `browse.Page` → JSON: `{title, subtitle, description, imageUrl, wideUrl, color, sections[{kind, title, subtitle, kicker, moreUrl, items[...]}], next, total}`; `item` alanları: `kind, id, catalogId, libraryId, title, subtitle, artist, album, artistId, albumId, artwork, wideArtwork, tallArtwork, videoUrl, color, textColor, durationMs, track, disc, explicit, isLive, uploaded, inLibrary, inFavorites, audioTraits, url, targetKind, targetId`.
- `Search(accountID, term)` → `{term, groups[{key, name, style, nextOffset, items[...]}]}`.

Henüz yok (Faz 1B/1C): `stream.resolve(trackId, quality)` (→ `amsdk.Session` / `playback.Request` → `playback.Stream`), `pcm.open(trackId)` (→ `player.Download`/`DecodedStream` veya `player.Engine`), Kotlin `FujitoneCore` sarmalayıcı, giriş ekranı; cihaz üzeri 16/44.1 ve 24/192 ALAC gerçek zaman ölçümü (Faz 1C `GoPcmPlayer` ile).

Kullanıcı akışı: giriş ekranı cihaza kurulduğunda Apple ID + şifre + cihaza gelen 6 haneli kod telefonun kendisine girilir; ardından `SignedIn()` doğrulanır.

---

## 0.4 Çalma yolu: çözücü sınırı nerede?

İncelenen dosyalar: `app/.../playback/PlaybackService.kt` (≈636 KB, 11 bin satır), `StableSessionPlayer.kt` (413 satır), `CrossfadeController.kt` (≈223 KB), `audio/PrecisionAudioSink.kt` (45 KB), `audio/PcmBoundary.kt`, `audio/bitperfect/**`, `audio/DspChain.kt`.

Bulunan somut bağlar:

- `PlaybackService.buildPlayer(...)` (satır ~4655–4675) Media3 `ExoPlayer.Builder` ile kuruluyor: özel `RenderersFactory` (silence skipping + SpatialAudioProcessor / EqualizerProcessor / TransitionFilterProcessor / LoudnessProcessor / KaraokeProcessor), `DefaultMediaSourceFactory` (satır 2217; `AudioCache.playbackFactory`, `DsdExtractorsFactory`, `SmbDataSource`), far-buffering `LoadControl`, `WAKE_MODE_LOCAL`.
- `StableSessionPlayer(initialSessionPlayer, …)` (satır 2358) ve çapraz geçiş için `StableSessionPlayer(next, …)` (satır 2435): `SimpleBasePlayer` alt sınıfı; `@Volatile private var delegate: Player = initial` — delegate bir **Media3 `Player`**'ı. Yani `StableSessionPlayer` zaten "herhangi bir Media3 `Player` delegate'i" fikri üzerine kurulu.
- `PrecisionAudioSink` bir Media3 `AudioSink` sarmalayıcısı: Media3 decoder'ından gelen PCM → `PcmBoundary.decode` → `AudioBlock` float32 → `DspChain` (Spatial → EQ → Transition) → `PcmBoundary.encode` → delegate `AudioSink`. Çıkış biçimi float veya 16-bit; bit-perfect için ayrı `bitperfect/` yığını (`BitPerfectAudioSink`, `BitPerfectRoutingSink`, `ExclusiveTransport`, `UsbDirectTransport`, `MixerTransport`, `LosslessOutput`, `OutputNegotiator`, `DirectAudioProbe`) var; kullanımların çoğu `PlaybackService.kt` içinde (13 eşleşme) ve `AudioOutputStatus`/`OutputNegotiator`/`AudioPipelineDialog`/`EqualizerScreen` ekranlarında.
- Sorun: Media3 kod çözücüleri (FFmpeg JNI ile ALAC/E-AC-3) **Faz 1'de kaldırılacak**; Go (`player`) PCM'i float32 interleaved üretiyor ve Android'de kendi çıkış arka ucu yok. Dolayısıyla "Media3 kaynağı çözsün, `AudioSink` bizim olsun" varsayımı Go çözücüyle doğrudan uyuşmuyor: PCM'i Media3'e sokmak için decoder'sız özel bir `MediaSource`/renderer (ya da ByteBuffer tabanlı sahte bir extractor) yazmak gerekir; ayrıca Media3 timeline/seek/gapless mantığı kendi çözücü ve extractor'ına bağlı.

### Karşılaştırma

| | Yol A: `GoPcmPlayer` (öneri) | Yol B: PCM'i Media3 `AudioSink`'ine adapte et |
|---|---|---|
| Çözme | Go `player` (`Download`/`DecodedStream`/`Engine`), PCM'i JNI'den bayt tamponu olarak Kotlin'e okur | Go çözer ama sonuç decoder'sız MediaSource üzerinden Media3'e verilir |
| Media3 rolü | Yalnız `MediaSession`/bildirim/kuyruk meta verisi; `StableSessionPlayer` delegate'i `GoPcmPlayer` (Media3 `Player`/`SimpleBasePlayer` uyumlu) | Media3 timeline/kuyruk/buffer + AudioSink zinciri |
| DSP/EQ/Spatial | Go PCM → (isteğe bağlı) mevcut float DSP → `AudioTrack`/Oboe; bit-perfect yolda **tamamen bypass** | Mevcut `DspChain`/`PrecisionAudioSink` yeniden kullanılır |
| Bit-perfect USB (Faz 7) | Go PCM → `BitPerfectRoutingSink`/`ExclusiveTransport`/`UsbDirectTransport` doğrudan beslenir (tam sayı PCM zaten Go'da) | Media3'ün float/16-bit dönüşümlerinden kaçınmak için yine özel yol gerekir (`PcmBoundary` 24/32-bit tam sayı koruyabiliyor) |
| Crossfade/AutoMix (Faz 8) | `CrossfadeController`'ın Media3'e bağlı kısımları Go PCM akışına yeniden hedeflenir; BitChord'un `playback/smart/*` + native loopmix/analyzer modülleri korunur | `CrossfadeController` Media3 varsayımlarına bağlı kalır; Go çözücü+önbellek+gapless ile sürtüşme sürer |
| Değişiklik maliyeti | Orta: `GoPcmPlayer` + Media3 `Player` facade; `PlaybackService`'in ExoPlayer kurulumu sadeleşir | Görünürde daha az dosya değişir ama decoder'sız MediaSource + yeni `AudioSink` uyarlaması + `PlaybackService` içi MediaSource kurulumu belirsizliği |

### Karar (öneri, Faz 1'de prototiple doğrulanacak)

**Yol A** seçilmeli. Plan v2 (B)'yi varsayılan sayıyordu; kanıt (Go `player/audio` Android arka ucu yok, Media3 FFmpeg decoder kaldırılıyor, `StableSessionPlayer` zaten delegate tabanlı) A'yı daha az sürtünmeli kılıyor.

Korunacak yapı taşları: `PcmBoundary` (tam sayı/float dönüşümü, 24/32-bit dahil), `DspChain` (float DSP, paylaşımlı çıkış), `bitperfect/**` + `native/exclusive` + `native/usb` + `native/dst` (bit-perfect tam sayı yolu, float DSP'yi atlar), `OutputNegotiator`, `LosslessOutput`, `DirectAudioProbe`. Go'da `DecodedStream` interleaved **float32** verir; 24-bit ALAC kaynağı için tam sayı yolu Go `player` içindeki tam sayı çözümleme/DSP bayraklarıyla veya C++ köprüsüyle ayrıca ele alınmalı (Faz 1/7).

Açık riskler: `CrossfadeController.kt` 223 KB ve Media3 `ExoPlayer` API'lerine yoğun bağlı — Faz 4/8'de yeniden yazım/uyarlama maliyeti; `PlaybackService.kt` 11 bin satırın sadeleştirilmesi; `AudioCache`, `Queue*`, `PlayerConnection`, `CastPlayback`, `WearBridge` gibi yan tüketicilerin `StableSessionPlayer`/`ExoPlayer` tiplerinden arındırılması.

---

## 0.5 Şarkı sözleri / TTML (statik)

- `amcore` içinde `lyrics` paketi var: `ttml.go` (18,3 KB) + `types.go` + `timing.go` + `queue.go` + `lrc.go` + `read.go`.
  - Apple TTML ad alanı: `http://music.apple.com/lyric-ttml-internal`, metadata: `http://www.w3.org/ns/ttml#metadata`.
  - Desteklenenler (kod taraması): `itunes:timing` (None hariç), `<head>` içinde `agent` (duet/rol sınıflandırması: `newSingerTracker`, `ttm:agent`), `translations`/`translation`, `transliterations`/`transliteration`, satır içi `ttm:role="x-translation"` çevirileri, `itunes:key`, `p` satırları ve kelime zamanlamaları (`begin`/`end`), `ResolveLines(doc, language)` ve `DetectLanguage`.
  - `ToLRC`/`FormatLRC` ile LRC'ye de çevrilebiliyor (BitChord'un mevcut LRC yoluyla uyum).
- API'ler: `amcore.(*Manager).Lyrics(ctx, adamID, LyricsOptions{Language, Script}) (string, error)`; `amsdk` üzerinden `data.Lyrics(ctx, song, ampapi.LyricsOptions)`; üst seviye `player.(*Player).Lyrics() (string, []lyrics.ResolvedLine, error)` (çalan parçanın sözleri, kuyruk/önbellek ile senkron).
- BitChord tarafı: `shared/src/jvmSharedMain/kotlin/com/music/bitchord/data/lyrics/TtmlLyrics.kt` (14,2 KB), `LyricsTranslation.kt` (26 KB), `TranslationLanguages.kt`; uygulama tarafında `ui/components/TranslationLanguageDialog.kt`. Plan gereği Apple TTML öncelikli kaynak olacak, mevcut parser'ın Apple TTML alanlarını (kelime zamanı, duet, `x-translation`) karşılayıp karşılamadığı Faz 6'da doğrulanacak.
- Canlı `l=en` örneği: **alınamadı** (hesap yok). Alındığında `docs/samples/lyrics-en.ttml` + `docs/samples/lyrics-en-resolved.json` olarak kaydedilecek.

---

## 0.6 Giriş / 2FA / hata tablosu

`core/fujitone/core.go` içindeki `wrapErr` eşlemesi (amcore `errors.go` sabitlerine dayanır):

| Go hatası (`amcore` / `amsdk`) | `Error.Code` | Kullanıcıya mesaj | Kategori |
|---|---|---|---|
| `ErrCredentialsUnusable` | `credentials` | Enter a valid Apple Account and password. | signIn |
| `ErrAuthenticationFailed`, `ErrUnauthorized` | `auth_failed` | Your Apple Account or password was incorrect. | signIn |
| `ErrTwoFactorCodeRejected`, `ErrInvalidTwoStepCode` | `twofactor_reject` | The verification code was incorrect. Try again. | signIn |
| `ErrLoginBusy` | `login_busy` | This sign-in is already in progress. | signIn |
| `ErrLoginPending` | `login_pending` | This sign-in expired. Start over. | signIn |
| `ErrLoginSessionNotFound` | `login_not_found` | This sign-in expired. Start over. | signIn |
| `ErrAccountLimit` | `account_limit` | Too many accounts are signed in on this device. | setup |
| `ErrNoAccount`, `ErrAccountNotFound` | `no_account` | No Apple Account is signed in. | signIn |
| `ErrSessionExpired`, `ErrReauthRequired`, `amsdk.ErrStaleAccount` | `session_expired` | Your session expired. Sign in again. | signIn |
| `ErrDeviceLimitReached` | `device_limit` | This Apple Account has reached its device limit. | unavailable |
| `ErrSubscriptionInactive` | `no_subscription` | This Apple Account does not have an active Apple Music subscription. | unavailable |
| `ErrRegionalUnavailable` | `unavailable` | This item is not available in your storefront. | unavailable |
| `amsdk.ErrSongID` | `song_id` | This song cannot be played. | — |
| `os.ErrClosed`, `amsdk.ErrClosed` | `closed` | The player was closed. | — |
| `context.DeadlineExceeded`, `context.Canceled` | `timeout` | The request timed out. Check your connection and try again. | — |
| diğer | `unknown` | Something went wrong. | — |

- `StartLogin` dönüşü: `{status: "needs_2fa" | "logged_in", loginId, account?}`; `SubmitTwoFactor(loginID, code)` aynı zarfı döndürür. `CancelLogin` bool. `SignOut(accountID, force)` tek hesap yoksa ve `force=false` ise `accounts` koduyla reddeder.
- `amcore.ErrorCategory(err)` ayrımı: `signIn` / `setup` / `unavailable` / `""` (boş).
- Canlı 2FA davranışı (kod süresi, tekrar gönderme, güvenilir cihaz, cihaz limiti) **hesap gerektirdiği için doğrulanamadı**; tablo statiktir.

---

## 0.7 BitChord oturum/erişim modeli — giriş kapısı envanteri

Bugünkü durum: uygulama **anonim olarak tamamen kullanılabilir**; `SignedIn` "YouTube hesabı bağlı mı" demek.

- `auth/SignedIn.kt` (927 bayt): `SignedIn.state(context)` → `AuthStore(context).isSignedIn` tabanlı `StateFlow<Boolean>`.
- `ui/MainViewModel.kt`: `authStore = AuthStore(app)`, `_signedIn = SignedIn.state(app)`, `val signedIn: StateFlow<Boolean>`; `requireSignIn(): Boolean = _signedIn.value`; onlarca `if (!_signedIn.value) return` koruması yalnız beğeni/kitaplık/abonelik gibi işlemleri kapatıyor.
- `MainActivity.kt` (7.047 satır): `val signedIn by viewModel.signedIn.collectAsStateWithLifecycle()` (satır 985). Tek "kapı" `AppSettings.onboardingComplete` (satır 875–880): `onboardingShown = remember { MutableTransitionState(!onboardingComplete) }`, `onboardingComplete` olunca `AnimatedVisibility` içinde `OnboardingScreen(signedIn, onNameChosen, onSignIn = { webSession = WebSessionMode.SIGN_IN }, onFinish = AppSettings::setOnboardingComplete)` (satır 5797–5816). `onFinish` onboarding'i kapatır, **giriş zorunlu değil**.
- Giriş akışı: `webSession: WebSessionMode?` (`SIGN_IN`, `SWITCH_CHANNEL`) → WebView tabanlı Google/YouTube Music oturumu (`WebSession.kt`, `YtMusicLoginScreen.kt`), `sign_in_youtube_music` / `choose_profile` stringleri.
- `signedIn` geçen dosyalar (eşleşme sayısı): `MainActivity.kt` 34, `ui/screens/SettingsSheet.kt` 9, `ListenTogetherScreen.kt` 7, `playback/PlaybackService.kt` 7, `AccountAndScrobblingScreen.kt` 5, `ui/components/SongActionsMenu.kt` 5, `OnboardingScreen.kt` 4, `MainViewModel.kt` 4, `SpotifyImportAlert.kt` 4, `DriveBackup.kt` 2, `DriveBackupScreen.kt` 1, `SignedIn.kt` 1.
- `auth/` klasörü: `AccountSessions.kt`, `AccountTransition*.kt`, `AuthStore.kt`, `EncryptedPrefs.kt`, `WebSession.kt`, `YtMusicLoginScreen.kt`, `DiscordLoginScreen.kt`, `SpotifyLoginScreen.kt`, `SpotifySignInIdentity.kt` → hepsi YouTube/Discord/Spotify hesap modeli.

### Giriş kapısı için yapılacaklar (Faz 1D/2A)

1. **Kaldır:** `OnboardingScreen` (anonim onboarding), `webSession`/`WebSession`/`WebSessionMode`, `YtMusicLoginScreen`, `DiscordLoginScreen`, `SpotifyLoginScreen`, `SpotifySignInIdentity`, `AccountSessions`, `AccountTransition*`, `AppSettings.onboardingComplete` tabanlı kapı.
2. **Ekle:** `AppGate` — `core.auth.signedIn()` / `accounts()` sonucu: oturum yoksa yalnız `SignIn` rotası (Apple ID → şifre → 2FA), oturum varsa `MainScaffold`; `FLAG_SECURE` girişte; splash "oturum denetleniyor".
3. **Değiştir:** `SignedIn.state(context)` kaynağı `FujitoneCore` olur; `MainViewModel.signedIn` bu akışa bağlanır; `requireSignIn` ve `signedIn` kontrolleri Apple oturumuna göre yeniden anlamlandırılır; `if (signedIn)` ile koşullu beğeni/kitaplık yolları Faz 4'te Go `library` API'sine bağlanır.
4. **Temizle:** `R.string.sign_in_youtube_music`, `choose_profile` ve Google/discord hesap stringleri; `SettingsSheet`/`AccountAndScrobblingScreen`/`DriveBackup*` içindeki hesap yolları.

---

## 0.8 Kaynak kodu taraması

Ayrıntılı taslak: **`docs/source-refactor.md`**. Özet sayılar:

- `app/.../data/sources/` 24 `.kt` dosyası, toplam **394.743 bayt** (`MusicSource.kt` 7.599, `SourceKind.kt` 7.599, `SourceRegistry.kt` 32.453, `SourceResolver.kt` 87.035, `AddonSource.kt` 27.437, `ModuleSource.kt` 31.401, `addon/*` ~92 KB, `module/*` ~61 KB, `JioSaavnSource.kt`, `YouTubeSource.kt`, `CleartextPolicy`, `DeviceCodecs`, `StreamLengthProbe`, `BoundedReads`).
- `data/sources` import eden dış dosyalar: `AudioCache.kt` 6, `PlaybackService.kt` 6, `Downloads.kt` 5, `SourcesScreen.kt` 5, `MainViewModel.kt` 5, `QualityUpgrade.kt` 5, `ProxyEditorAlert.kt` 4, `PlayerConnection.kt` 4, `MainActivity.kt` 4, `DirectSourceGate.kt` 4, `LyricsShareVideo.kt` 2, `Autoplay.kt` 2, `TrackAnalyzer.kt` 2, kalan 8 dosyada 1'er.
- `app/.../data/` alt klasör boyutları (yalnız app, `.kt`): `sources` 394.743; `settings` 136.630; `canvas` 116.444; `stats` 111.062; `listentogether` 92.399; `scrobbling` 70.391; `backup` 61.405; `webdav` 49.024; `innertube` 44.500; `remote` 33.857; `lyrics` 22.949; `smb` 18.882; `discord` 12.113; `jiosaavn` 10.302; `spotify` 6.548; `presence` 1.486; `web` 661. Ayrıca `shared/src/jvmSharedMain/.../data/` altında `innertube` (InnerTube.kt 64 KB, InnertubeParser.kt 100 KB, InnerTubeXResolver, StreamResolver 78 KB, potoken, UploadedTracks), `canvas`, `spotify`, `discord`, `presence`, `proxy`, `webdav` var.
- Hedef: `MusicSource`/`StreamRequest`/`SourceHealth` (uygulama içi kaynak soyutlaması) ve `SourceRegistry`/`SourceResolver` yerine `FujitoneCore` (Go). Kaynak ekleme/pazar/ayar ekranları (`SourcesScreen`, `SourceFormats`, `SourceKind`) tamamen kaldırılır.

---

## Kullanıcıdan gerekenler / alınan kararlar

**Alınan kararlar (kullanıcı, 2026-12-21):**
- Cihaz USB ile bağlı ve yetkili (Nothing A059, Android 17).
- iOS 27.2.1 ekran görüntüleri atlandı; bilinen iOS 27.2.1 anatomisi kullanılacak.
- Kalite: varsayılanlar **Wi‑Fi Lossless / hücresel + indirme High Quality / Atmos Automatic** olarak kalıyor; **Hi-Res Lossless** ve **Dolby Atmos** seçenekleri de eklenecek (plan § kalite).
- AutoMix: motor BitChord'da mevcut, yeniden yazılmayacak; Faz 8'de Go PCM'ine bağlanacak, o zamana kadar arayüzde kapalı. "Beta" etiketi için ek iş yapılmayacak.
- Apple hesabı: kullanıcı şifre/2FA paylaşmayacak; giriş ekranı hazır olunca bilgileri telefonun kendisine girecek.

**Hâlâ açık:**
1. Logo yönü/renk tercihi ve yazı tipi (sistem varsayılanı mı, Inter/Manrope mu) — Faz 2 öncesi.
2. `tv/`, `wearos/`, `backend/`, `tools/` kaldırma onayı (plan v2 kaldırılmış sayıyor; açık itiraz gelmedi).

## Plan v2'ye işlenecek düzeltmeler

| Plana yazılan | Düzeltme |
|---|---|
| Kotlin 2.3 | Kotlin 2.4.21, Compose plugin 2.4.21, org.jetbrains.compose 1.10.3, Gradle wrapper 8.11.1 (deprecation uyarısı; bastırma özelliği veya wrapper yükseltmesi) |
| JDK 21 | Bu derlemede JDK 17 kullanıldı; JDK 21 ile de denenmeli |
| `assembleDebug` | Flavor'lı görev: `:app:assembleDevDebug`; `-Pbitchord.bundleWear=false` PowerShell'de tırnaklı |
| `gomobile bind` komutu | `-ldflags=-extldflags=-Wl,-z,max-page-size=16384` + NDK 28 (veya r28+) şart; NDK 27 varsayılanı 4 KB hizalama |
| `amcore-hiro-go/browse` | `amcore-hiro-go/ampapi/browse` |
| gomobile dönüş tipleri | Struct değer dönüşü sessizce atlanır → işaretçi (`*Result`) döndür |
| `player` modülü | `github.com/SyngUp/amcore-hiro-go/player v1.11.1` ayrı modül; android/arm64 derleniyor+bağlanıyor; `player/audio` Android arka ucu yok |
| 0.4: plan (B)'yi varsayılan sayar | Kanıt ışığında öneri **Yol A** (`GoPcmPlayer` + `StableSessionPlayer` delegate); Faz 1'de prototiple doğrulanacak |
| `shared` KMP | `shared/src/jvmSharedMain` Windows derlemesinde ayrı hedef olarak çalışmadı; Faz 1'de netleştirilecek |
| `sharedUi` varlıkları | 21 dil kaynağı, Vazirmatn, Spotify logosu, Google ikonu hâlâ pakette (Faz 1 silme dalgası) |
