<p align="center"><img src="docs/images/logo.svg" width="112" alt="Pocket omp app icon"></p>

<h1 align="center">Pocket omp</h1>

<p align="center"><a href="README.md">한국어</a> | <b>English</b></p>

<p align="center">
  <a href="https://github.com/R00neyj/pocket-omp/actions/workflows/ci.yml"><img src="https://github.com/R00neyj/pocket-omp/actions/workflows/ci.yml/badge.svg?branch=main" alt="Build status"></a>
  <a href="https://github.com/R00neyj/pocket-omp/releases/latest"><img src="https://img.shields.io/github/v/release/R00neyj/pocket-omp" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/R00neyj/pocket-omp" alt="MIT license"></a>
  <a href="#install"><img src="https://img.shields.io/badge/Android-11%2B%20arm64-3DDC84?logo=android&logoColor=white" alt="Android 11+ arm64"></a>
</p>

An **unofficial** app for using [omp](https://omp.sh) on an Android phone, without a terminal.

> Not made, approved or endorsed by Stencil (omp) or Google (agy). The omp name and logo belong to their owners.

<p align="center"><img src="docs/images/hub.png" width="640" alt="The home screen, in Korean on the left and English on the right"></p>

## What it does

- **Develop on the phone:** installs tools such as Node.js, Python and Git on the device and lets omp work with them. No PC or server needed
- **Control the screen:** reads and taps in the apps you allow. Touch the screen and it stops
- **Pocket Pi, an agent:** one lasting chat that speaks up at the times you set, or when an app you chose sends a notification, and hands work to omp. You can rename it
- **Connected services:** use Notion, Gmail, Google Drive and Docs in a conversation. They start read-only, and Gmail goes no further than drafts. Search for other services to add them. Google needs [a client you create yourself](docs/connections.md) (docs in Korean)
- **With your computer:** install the [plugin](pc/README.en.md) for omp on your computer to share notes and to-dos with the phone and chat with Pocket Pi in a terminal
- **Choice of engine:** use Google's Antigravity CLI (agy) instead of omp
- **Korean and English:** add other languages with a [language pack](docs/design/foundations/i18n.md) (docs in Korean)

## Install

You need Android 11 or later on a 64-bit (arm64) device, and a subscription or API key for the AI you want to use.

1. Get the APK from [Releases](https://github.com/R00neyj/pocket-omp/releases/latest) and install it
   - Google Play Protect may suggest scanning the app. It sends an app it has not seen to Google, and the installation continues after the scan
2. Follow the app to install omp and tools, and connect an AI

New versions arrive in Settings > About.

On iPhone or iPad, try [Tern](https://stencil.so/tern), which drives your computer's sessions remotely.

## Before you use it

- Your conversations, the screens omp reads, the calendar and notifications you allow, and what is read from connected services are sent to the AI you connect
- Commands really run on this device. It asks first for those that are hard to undo, such as deleting or uploading
- Screen control is blocked in payment, authentication and major banking apps, but not every such app can be covered. See the [safety rules](docs/safety.md) (Korean)
- Each AI's own terms and fees apply

**Limits of liability:** the app is provided as is, without warranty of any kind. omp can delete files or run the wrong command. To the extent the law allows, the developer is not liable for any damage from using the app, including lost data, charges and account problems. Back up what matters first.

## Thanks

This app would not exist without these projects.

| Project | What it does here |
|---|---|
| **[omp (oh-my-pi)](https://omp.sh)** by Stencil | The engine. It does all the actual work |
| **[Termux](https://termux.dev)** | The development tools and package repository that make a phone a development environment |
| **[omp-termux](https://github.com/jamesandrs/omp-termux)** by jamesandrs | The build that runs omp natively on Android |
| **[omp-i18n-ko](https://github.com/allbegray/omp-i18n-ko)** by allbegray | Korean translation of omp's advanced settings |
| **[Agent Client Protocol](https://agentclientprotocol.com)** | How the app talks to the engines |
| **[Model Context Protocol](https://modelcontextprotocol.io)** | How screen control, the calendar and other phone features reach the engines |
| **[Antigravity CLI](https://antigravity.google)** by Google | The optional second engine. Not bundled; downloaded from Google |

## Libraries

| Library | License |
|---|---|
| [Jetpack Compose, Material 3, Material Icons, AndroidX](https://developer.android.com/jetpack/androidx) | Apache 2.0 |
| [Kotlin](https://kotlinlang.org), [kotlinx.coroutines](https://github.com/Kotlin/kotlinx.coroutines), [kotlinx.serialization](https://github.com/Kotlin/kotlinx.serialization) | Apache 2.0 |
| [Apache Commons Compress](https://commons.apache.org/proper/commons-compress/) | Apache 2.0 |
| [XZ for Java](https://tukaani.org/xz/java.html) | 0BSD |
| [Mermaid](https://mermaid.js.org) | MIT |
| [MathJax](https://www.mathjax.org) | Apache 2.0 |
| [Pretendard](https://github.com/orioncactus/pretendard), [JetBrains Mono](https://github.com/JetBrains/JetBrainsMono) | OFL 1.1 |

The license texts are in the app under Settings > About > Open-source licenses. Tools you install follow their own licenses.

## License

The code in this repository is under the [MIT License](LICENSE). It does not cover what others made, such as the omp name and logo and the fonts and translation listed above, which keep their own terms.

## Development

See [docs/release.md](docs/release.md) for building and releasing and [AGENTS.md](AGENTS.md) for the list of documents (Korean).
