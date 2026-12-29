# Momently

A local-first personal media journal for Android, iOS, macOS, Windows and Linux. No Momently account, service or network connection is required.

## What works offline

Create and edit entries, mark favorites, rate in half-point steps and correct an individual event without adding a duplicate. All four collections use the same local SQLite database. The interface follows the system language (Chinese or English) and light/dark appearance.

| Collection | What you can record |
| --- | --- |
| Movies | Title and release year, watchlist, dated or undated viewings, rewatches and notes. Timeline shows viewings across films. |
| Games | Platform, edition, play status, prior minutes and dated sessions. Total time includes prior minutes and all sessions. |
| TV series | Seasons and episodes, resume position in minutes, completed viewings and rewatches. Season zero is for specials. The watched count excludes specials and counts each regular episode once. |
| Music | Song, artist, optional album and track number, repeat listens and notes. |

Select **Search** or press Cmd/Ctrl K to search all collections by title, film year, game platform or edition, artist or album. Open a result to see its details. Press Cmd/Ctrl F in a collection list for local filtering. Wide windows show details alongside the list. Narrow windows have a bottom tab bar and a separate detail view.

## Find metadata and choose a cover

1. Save an entry locally and open its details. Select **Sources**, review the search text and choose **Search online**. Only that explicit search sends the query to the selected service.
2. Check the title, description and external ID. Choose **Link** to save a separate snapshot. Each entry can have one link per provider. Changing a link does not edit your local title, notes, ratings or history.
3. Open **Cover** to preview a local file, a public HTTPS image address or the poster of a linked TVmaze show. Apply the preview to save it on this device. Use only images you have permission to store.

| Service | Scope |
| --- | --- |
| [Wikidata](https://www.wikidata.org/) | All collections, English or Chinese. Results may include other types of items. Check the description before linking. |
| [TVmaze](https://www.tvmaze.com/api) | Series descriptions, premiere dates and optional poster previews. Data licensed under [CC BY-SA](https://www.tvmaze.com/api#licensing). |
| [MusicBrainz](https://musicbrainz.org/) | Recording titles, artist credits and recording IDs. No audio downloads. |

Images must be JPEG or PNG, up to 5 MiB, 4096 pixels per side and 8 megapixels. Use a direct HTTPS link without credentials, a query string, redirects or a fragment. Remote covers share a 32 MiB cache. Clearing it removes downloaded bytes across all collections and retains the links. Use the cover dialog to download again. File imports are independent copies and survive cache clearing. Unlinking TVmaze removes a cover obtained from that link.

## Back up and restore

1. Select **Backup** in the navigation bar (the archive box on small screens). Choose **Export JSON** and select a private destination. On desktop use a new filename. The app leaves existing files untouched.
2. On an empty installation, open **Backup** and choose the JSON file to preview. Check the movie, game, series, song and activity counts.
3. Confirm the restore, then return to the library. A nonempty library blocks restoration. Cancelling the preview leaves the database unchanged.

The file contains **unencrypted personal information**, including ratings, notes and dates. Keep it private. The current format is a whole-library UTF-8 JSON document up to 16 MiB. It preserves IDs, relationships and progress. It excludes linked provider data, external IDs, cover URLs, imported images, downloaded covers and credentials. Keep your original images separately. Never upload a private backup to a public repository.

This is a development build. Use test data. Backward compatibility between development builds is not guaranteed. Merging into an existing library and Emby/Jellyfin connections are planned.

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

- `media` defines media identities, entries, events, validation and library interfaces.
- `data` implements SQLDelight queries, transactions and platform database factories.
- `shared` owns the Compose UI, string resources and application composition.
- `desktopApp`, `androidApp` and `iosApp` launch the shared UI.

Desktop databases are named `momently.db` under `~/Library/Application Support/Momently` on macOS, `%LOCALAPPDATA%/Momently` on Windows, and `$XDG_DATA_HOME/momently` (default `~/.local/share/momently`) on Linux. Do not sync live SQLite files.

## Contributing

Follow [AGENTS.md](AGENTS.md). Check your own Git name and email. To enable the English Conventional Commit check for a new clone, run `git config --local core.hooksPath .githooks` after reviewing the hook. Example: `fix(data): preserve the rating when editing a viewing`.

[Product design](docs/DESIGN.md) · [Architecture and roadmap](docs/PLAN.md) · [Provider research](docs/research/providers.md) · [Project skills](docs/research/skills.md)
