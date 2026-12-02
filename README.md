# LinkLift Engine

The media extraction and download engine from [LinkLift](https://github.com/RajnishOne/linklift),
as reusable Android library modules. It resolves YouTube and Instagram links to downloadable
media, downloads it, merges the video and audio streams, and saves the result to shared storage.

## Modules

| Module | What it does | Depends on |
|---|---|---|
| `engine-core` | Media models, URL helpers, format selection, the HTTP client and cancellation helpers | OkHttp, coroutines |
| `engine-download` | Downloads with resume, size checks and cancellation; MediaMuxer merging; MediaStore publishing; handling for files that already exist | `engine-core` |
| `engine-instagram` | Instagram extraction from HTML, the embed page and GraphQL (Kotlin only, no Python) | `engine-core`, jsoup |
| `engine-python` | Embedded Python ([Chaquopy](https://chaquo.com/chaquopy/)) running [yt-dlp](https://github.com/yt-dlp/yt-dlp) and [Instaloader](https://github.com/instaloader/instaloader), plus QuickJS for YouTube JS challenges | `engine-core`, `engine-instagram` |
| `engine-mp3` | MP3 conversion with LAME (LGPL, see [its README](engine-mp3/README.md)) | coroutines |

Pick only the modules you need. For example, an Instagram-only app can use `engine-core`,
`engine-download` and `engine-instagram` without bundling Python or yt-dlp.
`InstagramExtractor` takes an optional `InstagramResolverPlugin` for a last-resort resolver;
`engine-python` provides one (`PythonInstagramResolver`).

## Using it

The engine is built from source, as a Gradle [included build](https://docs.gradle.org/current/userguide/composite_builds.html).
Add it as a git submodule:

```sh
git submodule add https://github.com/RajnishOne/linklift-engine.git engine
```

`settings.gradle.kts`:

```kotlin
includeBuild("engine")
```

`app/build.gradle.kts`:

```kotlin
dependencies {
    implementation("com.rjnsdev.linklift.engine:engine-core")
    implementation("com.rjnsdev.linklift.engine:engine-download")
    implementation("com.rjnsdev.linklift.engine:engine-instagram")
}
```

### Notes for `engine-python`

- Chaquopy can be applied in only one module per app. `engine-python` applies it, so your app
  must not.
- Building needs Python 3.13 on the host: either `python3.13` on `PATH`, or `python.path` in
  `local.properties`.
- Supported ABIs are `arm64-v8a` and `x86_64`. Your app's `abiFilters` must be the same set or a
  subset.
- QuickJS (`libqjs.so`) is run as an executable, so the app must keep native libraries extracted:
  `android:extractNativeLibs="true"` and `packaging.jniLibs.useLegacyPackaging = true`.
- yt-dlp and Instaloader are deliberately not pinned, so builds pick up the latest extractor
  fixes.

## Building and testing

```sh
./gradlew testDebugUnitTest lintDebug
python engine-python/src/test/python/test_resolvers.py   # needs: pip install yt-dlp yt-dlp-ejs instaloader
./gradlew connectedDebugAndroidTest                       # device tests for the muxer, publisher and MP3 encoder
```

## License

MIT, see [LICENSE](LICENSE). The exception is the LAME sources in `engine-mp3/src/main/cpp/lame/`, which are LGPL-2.0.
