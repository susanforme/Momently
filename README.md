# Momently

A local-first personal media journal for Android, iOS, macOS, Windows and Linux. No Momently account, service or network connection is required.

## What works offline

Create and edit entries, mark favorites, rate in half-point steps and correct an individual event without adding a duplicate. All four collections use the same local SQLite database. The interface follows the system language (Chinese or English). Under **Settings → Appearance**, choose **System**, **Light** or **Dark**. This preference stays on the device and is independent of library backups.

| Collection | What you can record |
| --- | --- |
| Movies | Title and release year, watchlist, resume position, dated or undated viewings, rewatches and notes. Timeline shows viewings across films. |
| Games | Platform, edition, play status, prior minutes and dated sessions. Total time includes prior minutes and all sessions. |
| TV series | Seasons and episodes, resume position in minutes, completed viewings and rewatches. Season zero is for specials. The watched count excludes specials and counts each regular episode once. |
| Music | Song, artist, optional album and track number, repeat listens and notes. |

Select **Search** or press Cmd/Ctrl K to search all collections by title, film year, game platform or edition, artist or album. Open a result to see its details. Press Cmd/Ctrl F in a collection list for local filtering. Switch between covers and a list. Wide windows have a sidebar and a detail drawer. Narrow windows have bottom navigation and a separate detail view. **Activity** groups recorded events across collections without inventing dates for status-only marks.

Choose **Select** in a collection or open the media manager in Settings. Select items, review the affected entries and confirm a favorite, tag or trash operation. Search also matches tags. Trashed items retain their history, covers and tags. Restore them from the trash. These actions never delete server media.

## Find metadata and choose a cover

1. Save an entry locally and open its details. Select **Sources**, review the search text and choose **Search online**. Only that explicit search sends the query to the selected service.
2. Check the title, description and external ID. Choose **Link** to save a separate snapshot. Each entry can have one link per provider. Changing a link does not edit your local title, notes, ratings or history.
3. Open **Cover** to preview a local file, a public HTTPS image address or the poster of a linked TVmaze show. Apply the preview to save it on this device. Use only images you have permission to store.

| Service | Scope |
| --- | --- |
| [Wikidata](https://www.wikidata.org/) | All collections, English or Chinese. Results may include other types of items. Check the description before linking. |
| [TVmaze](https://www.tvmaze.com/api) | Series descriptions, premiere dates and optional poster previews. Data licensed under [CC BY-SA](https://www.tvmaze.com/api#licensing). |
| [MusicBrainz](https://musicbrainz.org/) | Recording titles, artist credits and recording IDs. No audio downloads. |

Images must be JPEG or PNG, up to 5 MiB, 4096 pixels per side and 8 megapixels. Use a direct HTTPS link without credentials, a query string, redirects or a fragment. Imported originals live in application data. Remote downloads share a 32 MiB filesystem cache and 480 px previews have a separate 64 MiB budget. See [artwork storage](docs/research/artwork-storage.md). Clearing it removes downloaded bytes across all collections and retains the links. Use the cover dialog to download again. File imports are independent copies and survive cache clearing. Unlinking TVmaze removes a cover obtained from that link.

## Connect Emby and Jellyfin

1. Open **Settings → Servers**. Choose **Add server**, select the service and enter the HTTPS base address, including any proxy path. Use a trusted certificate. For Emby the app appends `/emby` if needed. Redirects, embedded credentials and HTTP URLs are rejected.
2. Sign in with a server account. Each account has its own library access, links and import position. The device saves the server address, name, username and identifiers. Passwords are never saved. **Sync settings → Remember sign-in** opts into secure device storage for the session token. Without that setting, sign in again after restarting. Sign out explicitly to request remote logout. If the server is offline, sign-out is local only.
3. Choose a library and review up to 40 movies and series per page. Check editions and years. For translated titles you can find a local entry manually. Ambiguous matches are skipped until you choose. Confirm each page to save it. Resume after signing in again, or restart from the beginning if the catalog order changed.
4. Open **Linked media** on the server account to check saved status offline, compare online or remove a link. For a series, choose missing episodes to import. Selecting all regular episodes excludes specials. Existing local episodes, notes and history are protected.
5. Compare a single linked entry before pulling or sending a favorite. A separate confirmation applies one change to one account. If a write cannot be verified, compare again before retrying.

| Per-item review | Emby | Jellyfin |
| --- | --- | --- |
| Favorite on a movie or series | Pull or send | Pull or send |
| Mark a movie or individual episode watched | Pull or send | Pull or send |
| Resume position on a movie or existing episode | Pull | Pull or send |
| Half-point movie or series rating | Unavailable | Pull or send |

Marking watched never creates a local viewing. Sending it requires a verified private session and zero remote progress. The server can update play counts and timestamps. Jellyfin can change Likes when you send a rating. Movie resume positions are editable in minutes and seconds. Local episodes store whole minutes. Check episode numbering before confirming. Momently never clears watched status remotely, uploads notes or reconstructs viewing history.

### Schedule a check

1. On an account, open **Sync settings**. Use **Check now** for a one-time refresh. Enable **Remember sign-in** and pick 15 minutes, one hour, six hours or daily for periodic checks. Both options start off.
2. Manual, scheduled and background checks refresh source snapshots only. They never change personal records or send edits to a server. Favorite differences wait for a manual decision. New titles and missing episodes still require explicit import.
3. Open **Sync settings → Preview watched changes** for one account. Watched wins when proposing a direction. Linked movies and explicitly linked episodes are eligible. Deselect any entries, choose **Skip all**, or confirm the selected batch. You can also use the advanced watched controls for one movie or episode.
4. A confirmation applies once to the selected account and items. Check the counts for local and server changes before confirming. A server write can affect play counts and timestamps. Emby writes are experimental. The app rechecks each item, skips stale suggestions and protects existing resume positions. After an interruption, preview again to see what remains.
5. Use **Review conflicts** to inspect differences and missing or changed identities. A missing entry does not delete a record. Recheck the link before choosing a direction. Interrupted runs resume after the last committed entry.
6. Android uses WorkManager with a network constraint. iOS grants time opportunistically with Background App Refresh. Desktop checks run while the app is open. With a supported system tray, enable the keep-running option in the tray menu for this session to keep checking after the window closes. Quitting stops the process.

Remembered sessions use Android Keystore with encrypted app-private files, Apple Keychain, Windows Credential Manager or Linux Secret Service. Linux needs libsecret and an unlocked keyring. If secure storage is unavailable, use a session-only login. Forgetting a sign-in removes the saved token and disables periodic checks. Signing out also disconnects the current session. Server credentials and job data are excluded from JSON backups.

Use a test account first. Jellyfin 12.4 was exercised with an isolated test library. Emby coverage comes from its OpenAPI description and simulated responses. See [provider verification and limitations](docs/research/providers.md).

## Back up and restore

1. Open **Settings → Import and export**. Choose **Export JSON** and select a private destination. On desktop use a new filename. The app leaves existing files untouched.
2. On an empty installation, open **Settings → Import and export** and choose the JSON file to preview. Check the movie, game, series, song and activity counts.
3. Confirm the restore, then return to the library. A nonempty library blocks restoration. Cancelling the preview leaves the database unchanged.

The file contains **unencrypted personal information**, including ratings, notes and dates. Keep it private. The current format is a whole-library UTF-8 JSON document up to 16 MiB. It preserves IDs, relationships and progress. The default backup includes tags, trash and removed events. Enable the artwork option to include imported originals, public metadata and cover links. Original images can retain private EXIF locations. The 16 MiB limit includes Base64 encoding overhead. A larger export fails explicitly. Keep original files separately when using the compact export. Both modes exclude downloaded covers, thumbnails, media server accounts, bindings, checkpoints and credentials. Never upload a private backup to a public repository.

This is a development build. Use test data. Backward compatibility between development builds is not guaranteed. Restoring a backup currently requires an empty library.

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

### Optional Stitch MCP

For design work, set `STITCH` in the environment that starts Codex. For a Cloud HTTP secret, allow `stitch.googleapis.com`. The [project configuration](.codex/config.toml) maps the variable to the `X-Goog-Api-Key` header. Keep the key out of Git. In a trusted checkout, start a new Codex session and run `codex mcp get stitch` from the repository root to check discovery. The app and builds work without Stitch.

## Ownership

- `media` defines media identities, entries, events, validation and library interfaces.
- `data` implements SQLDelight queries, transactions and platform database factories.
- `shared` owns the Compose UI, string resources and application composition.
- `desktopApp`, `androidApp` and `iosApp` launch the shared UI.

Desktop databases are named `momently.db` under `~/Library/Application Support/Momently` on macOS, `%LOCALAPPDATA%/Momently` on Windows, and `$XDG_DATA_HOME/momently` (default `~/.local/share/momently`) on Linux. Do not sync live SQLite files.

## Contributing

Follow [AGENTS.md](AGENTS.md). Check your own Git name and email. To enable the English Conventional Commit check for a new clone, run `git config --local core.hooksPath .githooks` after reviewing the hook. Example: `fix(data): preserve the rating when editing a viewing`.

[Product design](docs/DESIGN.md) · [Architecture and roadmap](docs/PLAN.md) · [Provider research](docs/research/providers.md) · [Project skills](docs/research/skills.md)
