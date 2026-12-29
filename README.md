<p align="center">
  <img src="docs/logo.svg" width="96" alt="Sift logo">
</p>

<h1 align="center">Sift</h1>

<p align="center">
  A light Android log reader: live logs, the kernel log, crash reports and recordings.<br>
  Ask AI what went wrong, with your own key.
</p>

<!-- screenshots -->

---

## What it does

- **Live logs:** main, system, crash, radio, events and the kernel log (dmesg, needs root), with search, saved filters and details for every line.
- **Crash watch:** tells you when an app crashes, and keeps Java, native and ANR reports in readable form, grouped by app.
- **Recording:** record everything or only the apps you pick, pause, mark a moment, save the last few minutes, or open an app and record until it crashes.
- **Ask AI:** a chat about a crash, a recording or the last minutes. It works with Claude, OpenAI, Gemini, or your own OpenAI-compatible server. You bring the key, and can set a daily limit.
- **What's busy:** see which apps fill the log.

No ads and no tracking. The internet is used only when you ask AI.

## Light in the background

A small native program reads the log straight from Android's log service instead of parsing `logcat` text. While you're not looking at the logs, it waits only for crashes and doesn't poll on a timer. When you record one app, other apps' lines are dropped before they reach Sift.

## Install

1. Get the APK from [Releases](../../releases). Android 8.0 or newer.
2. Open Sift and choose how it may read the logs:

| | Root | Shizuku | One adb command |
|---|---|---|---|
| App and system logs | ✓ | ✓ | ✓ |
| Crash reports | ✓ | ✓ | ✓ |
| Kernel log (dmesg) | ✓ | — | — |

The adb command is needed only once:

```bash
adb shell pm grant com.lazyexec.sift android.permission.READ_LOGS
```

This is an early version. It has mostly been tested with root on one recent Android phone. Android 11 and older are untested, so [reports](../../issues) are welcome.

## Privacy

Before asking AI, Sift shortens the log and hides things that look like email addresses, IP addresses, tokens and keys. It can miss something, so read [SECURITY.md](SECURITY.md) before you send logs from sensitive apps.

## Build

```bash
./gradlew testDebugUnitTest assembleRelease
```

You need JDK 17+, the Android SDK (compileSdk 36) and an NDK. Every push is tested and built by CI. A `vX.Y.Z` tag publishes a signed release when the `SIFT_KEYSTORE_*` repository secrets are set.

## License

[MIT](LICENSE). Bundled third-party components are listed in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).
