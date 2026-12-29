# Momently

A local-first personal media journal for Android, iOS, macOS, Windows and Linux. No Momently account, service or network connection is required.

The first slice focuses on movies. Add or edit a title and release year, mark favorites, filter the watchlist, log repeat viewings, and rate a film in half-point steps. Open Timeline to browse viewings across films and correct a date or note. The library lives in a local SQLite database. The UI follows the system language (Chinese or English) and light/dark appearance.

Games, television, music, backup, third-party metadata and Emby/Jellyfin integration remain planned. This is a development build. Use test data until migrations and backup have been exercised.

## Development

Use a full JDK 21 and the checked-in Gradle wrapper. First builds require access to Maven Central, Google Maven and Gradle distributions. Run from the repository root. On Windows use `gradlew.bat`.

| Target | Command | Requirements |
| --- | --- | --- |
| Desktop | `./gradlew :desktopApp:run` | Graphical session |
| Desktop tests | `./gradlew :media:desktopTest :data:desktopTest :shared:desktopTest` | Use `xvfb-run -a` on headless Linux |
| Desktop app image | `./gradlew :desktopApp:createDistributable` | Run on each destination OS |
| Android | `./gradlew :media:testAndroidHostTest :androidApp:assembleDebug` | Android SDK 37.1 and build tools, Android 8.0+ device |
| iOS | `./gradlew :media:iosSimulatorArm64Test` | Apple Silicon Mac, Xcode and iOS simulator |

For iOS, install XcodeGen and run `cd iosApp && xcodegen generate && open Momently.xcodeproj`. Select the Momently scheme and a simulator. The build phase creates and embeds the shared framework. Signing a physical-device build requires a development team.

The [verification workflow](.github/workflows/verify.yml) defines the cross-platform checks. A green desktop test does not establish Android or iOS behavior. Test reports are in each module's `build/test-results` directory.

## Ownership

- `media` defines the shared movie model, validation and library interface.
- `data` implements SQLDelight queries, transactions and platform database factories.
- `shared` owns the Compose UI, string resources and application composition.
- `desktopApp`, `androidApp` and `iosApp` launch the shared UI.

Desktop databases are named `momently.db` under `~/Library/Application Support/Momently` on macOS, `%LOCALAPPDATA%/Momently` on Windows, and `$XDG_DATA_HOME/momently` (default `~/.local/share/momently`) on Linux. Do not sync live SQLite files.

## Contributing

Follow [AGENTS.md](AGENTS.md). Check your own Git name and email. To enable the English Conventional Commit check for a new clone, run `git config --local core.hooksPath .githooks` after reviewing the hook. Example: `fix(data): preserve the rating when editing a viewing`.

[Product design](docs/DESIGN.md) · [Architecture and roadmap](docs/PLAN.md) · [Provider research](docs/research/providers.md) · [Project skills](docs/research/skills.md)
