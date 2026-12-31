# Momently

A local-first personal media journal for Android, iOS, macOS, Windows and Linux. No Momently account, service or network connection is required.

[Release Momently](https://github.com/susanforme/Momently/actions/workflows/release.yml) builds a selected branch. Leave all platform boxes empty to build all five. Choose `artifacts` for a dry run. The default publishes a prerelease. See the [packaging and signing guide](docs/RELEASE.md).

## What works offline

Create and edit entries, mark favorites, rate in half-point steps and correct an individual event without adding a duplicate. All four collections use the same local SQLite database. Under **Settings → Language**, choose Chinese, English or the system default. Set a separate metadata language or follow the interface. Individual searches can override that preference. Under **Settings → Appearance**, choose **System**, **Light** or **Dark**. Turn on **Reduce motion** for instant Material transitions and static loading feedback. A zero animation duration scale also enables reduced motion. On desktop, Momently follows the macOS and Windows motion preferences and the Linux desktop animation preference when available. Display preferences stay on the device and are independent of library backups.

Open **Settings → Appearance → Font and size** to choose Stitch, system, serif, monospace or one trusted, licensed TTF/OTF file up to 32 MiB. Preview text in both languages and choose a size from 90% to 150%. Reset keeps your imported file. Remove deletes only the app copy. Font files are excluded from library backups. See [font behavior and platform limits](docs/research/fonts.md).

| Collection | What you can record |
| --- | --- |
| Movies | Title, original title, release year or premiere date, genres, synopsis, directors, cast, personal review, watchlist, resume position, dated or undated viewings, rewatches and notes. Timeline shows viewings across films. |
| Games | Platform and edition, developer, publisher, genre, release date, start and completion dates, play status, prior minutes and dated sessions with individual notes. |
| TV series | Seasons, expected counts, episode names, air dates, resume minutes, viewings and rewatches. Season zero holds specials. Each watched regular episode counts once. |
| Music | Song, primary artist, ordered guest artists, genre, primary album and other releases, disc and track numbers, repeat listens and notes. Browse **Artists** and **Albums** for track lists and listen counts, then open a song to edit it. |

In a song, open **Album appearances → Add album** to place the same recording on a compilation or another release. Each appearance can have a different album artist, disc and track number. Unlinking an additional album preserves the recording, ratings and listening history. Record a different performance as a separate song.

If you linked a MusicBrainz recording, open the blank album form and choose **Browse releases on MusicBrainz**. Pick an edition and then the disc and track. Only exact recording matches are offered. Check the credits and save the draft to add the appearance. This keeps your song, primary album and listens intact. Two editions with the same credited artist and album title still share a local album. Use a distinguishing title when needed. Following a track from a compilation keeps that album selected. If the next MusicBrainz page fails, return to the previous results without reloading them.

Link games across platforms, editions, remakes or DLC without combining playtime. Both endpoints must be new to append a relationship from a backup.

When reviewing TVmaze episodes, compare changed titles, moved episodes, conflicting IDs and occupied numbers. Missing source episodes stay in the local library. Select only genuinely missing episodes for import.

In a series, **Next** uses gaps in a season with a consistent expected count. Otherwise it opens the first known unwatched regular episode. **Manage episodes** starts with nothing selected. Choose a season and mark or unmark specific episodes. To fill gaps, enter a last episode number (1–1000) and select the missing episodes to create. Changing the scope resets the selection. This only changes independent watched marks. Existing viewings and resume positions are protected.

### Import playtime from Steam and Epic Games

In **Games → Add → Import from platform**, choose a store, sign in and review the games before confirming. Sign in once or choose to remember the session in the system credential store until authorization expires. Forgetting a session keeps imported records and any separately saved Steam API key. All requests go from this device to the store. There is no Momently account or token relay. These community integrations can change when the stores change their login services.

- **Steam** — Scan the temporary QR code with Steam Guard on another device. Check the account and device in Steam before approving. You can also use your SteamID or profile URL with a personal Steam Web API key. Saving the key in the device vault remains optional.
- **Epic Games on desktop** — If you already use Heroic, choose its [data folder](docs/research/platform-library.md#epic-本机时长) to preview Epic games and local playtime without a login. These counters may differ from Epic cloud totals. Browser sign-in appears only on configured installations and requires [an authorized Epic OAuth client](docs/research/platform-library.md#epic-桌面登录) with access to the library and playtime services. A standard Epic account or basic profile grant alone does not provide that access. The application ships no shared client secret, interpreter or embedded browser. Desktop and mobile users can import Epic game lists and installation manifests. These files contain no verified playtime.

Repeating an import updates the account's lifetime total. Missing times preserve known values. No dated play sessions are inferred. Cancelling before confirmation leaves your records unchanged.

### Records and statistics

On phones, use the **Activity** and **Stats** tabs. On desktop, open the records view and switch to statistics. Select a week, month, year or the whole library, then choose a category to inspect the underlying entries. Counts include repeat experiences. Duration totals use dated sessions and known running times. A watched cut takes precedence over catalog data. Music listens count even when their length is unknown.

### Find and organize entries

- Optional search history is off by default. Turn it on in Search to keep up to 15 confirmed queries on this device. Turning it off clears them. History is excluded from backups.
- Search includes saved translated descriptions, credits, alternate releases, episode titles and TVmaze episode IDs. For cast or directors you can omit Chinese or Japanese middle dots. Type an ISO date to find a premiere, release or broadcast. Activity filters use the dates of personal events.
- Open search in the current page header on phones. The desktop search panel shows local query time and highlights the first result. Use the arrow keys and Enter to open a match.
- Global search shows 50 matches at a time. Use **Load more results** below the list to expand the selection.
- Open **Search** with Cmd/Ctrl+K. Type a title, tag, game platform, edition, developer, publisher, genre, artist or album, or apply filters without a keyword. Choose any combination of media types, favorites, a personal rating range, release years, activity dates, statuses and tags. A date filter requires a real, dated event in range. Selected statuses are alternatives. All selected tags must match. A rating range excludes unrated entries. Years apply only to movies and games with known release years. Search terms, filters and the selected activity period stay in memory while switching tabs. They reset when the library closes.
- Use Cmd/Ctrl+F within a collection list or the media manager. Combine shelf filters with search and sort rated entries in either direction. Esc closes the current detail or backs out of the current selection. Wide windows use a sidebar and detail drawer. Narrow windows use bottom navigation and a separate detail view.
- Choose **Select** in a collection or open **Settings → Media and trash**. Review the selected entries before changing favorites, adding or removing tags, or moving them to the trash. Restore entries with their history, tags and artwork. These actions leave server media untouched. On desktop, Shift selects a range, Cmd/Ctrl+A selects filtered entries and a right-click opens actions for the selection.
- **Activity** shows recorded events, category totals, play minutes, monthly trends and the three most active titles. Filter by year, month or unknown date. Undated events stay out of monthly totals. Game totals include prior minutes, while Activity counts only individual sessions. Resume positions and watched marks alone create no events. Remove a single event here, then undo immediately or restore it from the removed events list.

## Find metadata and choose artwork

Look up a source while creating a game, series or song. Review the candidate and save the record to keep the association. An invalid source rolls back the entire addition. Linking the same Wikidata item in different languages keeps each translation. Switching the item or unlinking clears its translations.

From a saved entry, open **Sources**, select a provider and start a search. Check the description and external ID before linking. Each supported link saves a separate snapshot without changing your own title, rating, notes or history. When adding a movie, **Look up a movie** lets you choose a Wikidata title and link it on save.

| Service | Scope |
| --- | --- |
| Steam, IGDB and SteamGridDB | Link a public game page by address, Steam AppID, IGDB slug or SteamGridDB number. Open the generated URL to verify the game. If no Wikidata item is linked, check an existing Steam or IGDB ID against Wikidata and confirm a matching edition. The app does not scrape store pages or download artwork from them. |
| [Wikidata](https://www.wikidata.org/) | All collections, English or Chinese. Results may include other types of items. |
| [TMDB](https://www.themoviedb.org/api-terms-of-use) | Connect once in **Settings → Data → Online sources** with your own API Read Access Token for personal, noncommercial use. Movies and series share this device’s secure credential. Select a result to load its poster, community rating, synopsis and credits. Link existing entries from Sources. Snapshots expire after 150 days and posters after at most 7 days. Disconnecting clears the token and TMDB cache while keeping personal records. |
| [TVmaze](https://www.tvmaze.com/api) | Series descriptions, premiere dates and optional poster previews. Data licensed under [CC BY-SA](https://www.tvmaze.com/api#licensing). |
| [FreeToGame](https://www.freetogame.com/api-doc) | Free PC and browser games. The app fetches the public catalog, matches English titles locally and offers a thumbnail for a linked game. |
| [MusicBrainz](https://musicbrainz.org/) and [Cover Art Archive](https://coverartarchive.org/) | Link a recording, then choose **Find release covers**. Check the release before previewing its front cover. The lookup checks up to 25 releases. No audio downloads. |

This product uses TMDB and the TMDB APIs but is not endorsed, certified, or otherwise approved by TMDB.

Open **Cover** and pick a role before previewing and applying an image. Each entry supports one cover and one backdrop. Movies, series and games also support a logo. Games have a screenshot slot and songs can have an artist image. Replacing one role leaves other roles intact. Use only images you have permission to store.

- Choose a local file or a direct public HTTPS URL without credentials, query parameters, redirects or a fragment. Images must be JPEG or PNG, up to 5 MiB, 4096 pixels per side and 8 megapixels.
- Provider images are cover options after linking. For a private server poster, use **Servers → Linked media**. Review and confirm it in the same signed-in session. A changed session or failed confirmation requires a fresh preview.
- In the phone data source settings, enable original covers and posters for new versioned backups. The preference stays on this device. Existing plans are unchanged. To transfer original game screenshots, choose a ZIP archive on the backup screen.
- **Settings → Image storage** shows imported originals, downloads and thumbnails separately. Refresh the storage totals or confirm clearing the cache for all collections. Imported files and links survive. Remote images expire after at most seven days. The app declines images that forbid storage, require revalidation or disallow transformations. Download public images again from the entry and preview private posters again through their server account. See [artwork storage and limits](docs/research/artwork-storage.md).

### Keep a separate original

Open an entry, select **Cover** and the desired image role. For a file originally imported from your device, choose **Save original file**. Review the privacy warning and select a private destination. The file retains its original bytes, including any embedded location. Choose a new filename on desktop. Cancelling leaves the library untouched. Unavailable originals, server posters, URL downloads and provider caches are excluded. To restore the image after importing a text-only backup, select that role, open the saved file and confirm its preview.

### Repair an imported image

Under **Settings → Image storage**, refresh to check sizes or run **Check originals** to verify file contents against saved SHA-256 checksums. Older imports may lack checksums. The report lists affected entries and image roles, including entries in the trash. Restore a trashed entry first, then open its artwork, select the affected role, preview your replacement and confirm. Clearing the cache cannot recover a missing original.

An unreadable original or checksum mismatch stops an export with artwork. You can still export your journal without artwork. Records-only JSON uses v1. JSON with artwork uses v2 and requires a matching checksum for each embedded original. Import rejects unsupported combinations before writing. A checksum can reveal accidental damage. Only restore files you trust.

On desktop, drag a single local image onto the artwork panel for the selected role. Check the preview and confirm to keep it. Cancelling leaves the original file and current image unchanged.

For a show linked to TVmaze, open the episode import, choose a season and select missing episodes. Confirm to add titles and air dates without marking anything watched. Imported episode credits remain available even if you later remove the show link. Episode data comes from [TVmaze](https://www.tvmaze.com/api#licensing) under [CC BY-SA](https://creativecommons.org/licenses/by-sa/4.0/).

## Connect Emby and Jellyfin

1. Open **Settings → Servers**. Choose **Add server**, select the service and enter the HTTPS base address, including any proxy path. Use a trusted certificate. For Emby the app appends `/emby` if needed. Redirects, embedded credentials and HTTP URLs are rejected.
2. Sign in with a server account. Each account has independent links and import positions. The device saves the server address, name, username and identifiers. Passwords are never saved. **Sync settings → Remember sign-in** opts into secure device storage for the session token.
3. Choose a library. Regular imports show up to 40 movies and series per page. Check editions and years. For translated titles, find a local entry manually. Ambiguous matches start skipped. Confirm each page to save it. Resume later or restart if the catalog order changed.
4. To find unlinked items, choose **Check for new items**. This reads up to 20 pages at a time. Open a page to fetch it again with nothing selected. Import only the entries you choose. This path preserves the regular import position.
5. Open **Linked media** to inspect saved status offline, compare online or remove a link. For a series, choose missing episodes to import. If a local episode already uses the same number, review its title, season and source before linking. To undo the association, unlink just that episode for this account. **Saved episode links** lists local mappings even when signed out. Search a title or server ID there to remove an outdated link without contacting the server. Selecting all regular episodes excludes specials. Importing episodes preserves existing local episodes, notes and history.
6. Preview a single field before pulling or sending changes. Confirm the target account and item. If a write cannot be verified, compare again before retrying.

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
3. Open **Sync settings → Preview watched changes** for one account. Watched wins when proposing a direction. Linked movies and explicitly linked episodes are eligible. Deselect any entries, choose **Skip all**, or confirm the selected batch. The preview counts entries excluded by access, identity, availability or playback state. An interrupted confirmation reports only verified changes. Start a new preview to continue. You can also use the advanced watched controls for one movie or episode.
4. A confirmation applies once to the selected account and items. Check the counts for local and server changes before confirming. A server write can affect play counts and timestamps. Emby writes are experimental. The app rechecks each item, skips stale suggestions and protects existing resume positions. After an interruption, preview again to see what remains.
5. Use **Review conflicts** to inspect differences and missing or changed identities. A missing entry does not delete a record. Recheck the link before choosing a direction. Interrupted runs resume after the last committed entry.
6. Android uses WorkManager with a network constraint. iOS grants time opportunistically with Background App Refresh. Desktop checks run while the app is open. With a supported system tray, enable the keep-running option in the tray menu for this session to keep checking after the window closes. Quitting stops the process.

### Sign out or remove an account

Remembered sessions use Android Keystore with encrypted app-private files, Apple Keychain, Windows Credential Manager or Linux Secret Service. Linux needs libsecret and an unlocked keyring. If secure storage is unavailable, use a session-only login.

- **Forget sign-in** stops scheduled checks and removes the saved token. An active session stays connected.
- **Sign out**, or **Clear sign-in and posters** when disconnected, also clears this account’s private posters. Records and links remain. If secure storage is locked, unlock it and retry.
- **Remove account** also removes the profile and its links. Local records and server media remain. Remote logout is best effort. If the server is unreachable, check and revoke the session there when it is available.

In a server review, compare favorites or movie progress for the filtered list. Jellyfin movies and series also support a rating review. Check individual episode progress from the episode list. Each batch handles one field. Rows start skipped. Select a direction per row and review the total before confirming. Changes are rechecked one by one. A failed or interrupted batch can leave earlier selections applied. Open a fresh review before retrying.

If an individual lookup returns 404 or 410, recheck the item or keep the local link. Missing access does not prove deletion. Confirming removal checks the same account and item again. Only the local binding and associated private poster can be removed.

Use a test account first. The Linux client was exercised against local Emby 4.10.3.0 and Jellyfin 12.4 test libraries. Other server versions and account permissions may differ. See [provider verification and limitations](docs/research/providers.md).

## Back up and restore

Open **Settings → Backup and restore → Backup vault and sync**. [Windows and Android walkthrough, storage and recovery](docs/VAULT.md) (Chinese).

- Use one initialized, dedicated private GitHub repository or an existing HTTPS WebDAV directory for all your devices. Desktop can also use an absolute backup path. Local named folders stay on the device.
- Preview and confirm sync on the first device, then do the same on the second one. Offline edits merge against each device's last shared revision. Review incoming and outgoing changes, choose a side for conflicting fields, then confirm or skip. A stale preview requires a fresh comparison. Repeat on the first device to receive later changes. No automatic write to personal records or media servers.
- Scheduled backups create independent recovery points in the same location. They never confirm device sync. Choose 1, 6, 24 or 168 hours. The first snapshot runs when enabling the schedule. Desktop needs a running app. Mobile background execution depends on system scheduling. Enabling a schedule requires working platform secure storage.
- Versioned backups default to password encryption, use incremental blocks and allow up to 64 MiB of serialized data. The history screen lists the latest 100 versions. Restoring into an existing library skips conflicting IDs. Use a fresh library for a full restore.
- **Keep a separate copy of your password.** There is no recovery service. Use a new destination to change protection mode or password. Never share an active database or put personal backups in this project's public repository.

### Single-file transfer

1. Open **Settings → Backup and restore**. Choose **Export JSON** and select a private destination. On desktop use a new filename. The app leaves existing files untouched.
   To split a large library, choose **Choose entries for a smaller JSON file**. Search by title or tag and select across collections. Trash is a separate tab. Under **Review selected**, check the count and artwork choice before exporting. Export related games together. Keep each entry and all its originals in one file. If one entry alone exceeds the limit, export without originals and keep its files separately. The selection only applies to JSON.
2. Open **Settings → Backup and restore** and choose the JSON file to preview. Check the movie, game, series, song and activity counts. Choose **Review entries and choose what to import** to see individual conflicts or select a subset. Keep related games together, preview your selection, then confirm.
3. An empty library supports full restore. In an existing library, review additions and skipped entries before confirming. Cancelling leaves the database unchanged.
4. Append skips a whole entry if its ID or a child ID conflicts, including in the trash. Matching titles with different IDs stay separate. Exact artist names and album titles under that artist are reused. Reopen the file if the selection changes. There is no batch undo.

JSON exports default to password encryption. Plaintext requires an explicit choice for that export. XLSX and CSV are always plaintext. Each final file is limited to 16 MiB, including encryption and encoding overhead. Save it privately.

- JSON preserves IDs, relationships, progress, ratings, notes, dates, tags, trash and removed events. The optional artwork setting includes imported originals, public metadata snapshots and image references. Originals may contain location data. Base64 encoding counts toward the size limit. Keep separate copies if you omit originals.
- Both JSON modes preserve TVmaze episode IDs for attribution and exclude downloaded images, private server posters, thumbnails, accounts, bindings, checkpoints and credentials.
- Choose **XLSX** for four filterable worksheets (Games, Movies, Series, Music) with frozen headings, or **CSV** for one combined table. Both summarize active titles, ratings, favorites, tags and activity. XLSX cells support up to 32,767 characters.
- Neither spreadsheet can restore a library. Both omit trash, private notes, images and server data. Formula-like text is stored as text in XLSX and escaped in CSV. The exporter drops fields or tags that appear to contain paths, links or credentials. Check for personal data before sharing.

Use test data during development. Momently opens only the current database version and does not upgrade or reset other libraries. Before switching builds, export your records and keep an offline copy of the closed library and its originals.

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

Regular runs test the Intel Mac desktop build, cross-compile the unsigned iPhone app on a separate Intel runner and use macOS 26 on Apple Silicon for iPhone simulator tests. A manual run also exercises the Apple Silicon desktop build. Choose the installer option to retain separate unsigned Mac installers for both architectures. The simulator checks the actual app database and foreign keys before capturing a screenshot.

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

Follow [AGENTS.md](AGENTS.md). Check your own Git name and email. To enable the English Conventional Commit check for a new clone, run `git config --local core.hooksPath .githooks` after reviewing the hook. An example subject is `fix(data): preserve the rating when editing a viewing`.

[Product design](docs/DESIGN.md) · [Architecture and roadmap](docs/PLAN.md) · [Provider research](docs/research/providers.md) · [Project skills](docs/research/skills.md)
