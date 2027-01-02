# Privacy Policy

Torsher Touch, Touch TV and Torsher Virtual Touch · Updated January 2, 2027

The apps connect to the Torsher server you choose. None of these apps include advertising or analytics software. The apps do not send your viewing history or crash reports to the developer.

## What your server receives

Your server receives sign-in and device pairing information, session cookies and a profile identifier. For the catalog and player, Touch sends searches, movie and episode selections, ratings, list changes and playback position. Recommendations use the active profile’s viewing history and ratings.

Your server supplies its own interface and control panel. Its interface can read the app version and supported video and audio formats. The control panel can access files you select in it. Pages and the player can load data from other servers. Each service that receives a network request sees your connection’s IP address.

Choose a server you trust and use an `https://` address. HTTP sends passwords, files and other data without encryption.

## Optional features

**Torsher Virtual Touch cinema** uses OpenXR on the headset to position the screen and respond to input. When hand tracking is enabled, the app receives joint positions, pointing direction and pinch state. It does not store or upload this tracking data. You can also use the controllers.

Torsher Virtual Touch keeps projection and stereo preferences on the headset, keyed by a hash of the server address, local account and file identifier. These preferences contain no title or stream URL. Reset to automatic removes the override for the current file.

**HyperHDR lighting in Touch TV** is off by default. When enabled, Touch TV sends downscaled video frames without audio during playback to the private IPv4 address you enter over unencrypted TCP. Use a trusted network and receiver. Touch TV does not store the frames. The connection test reads the HyperHDR version and status without sending video. The TV stores the address and switch for all accounts. To remove the address, turn off sharing, clear the field and select Save.

- **Ratings import.** The original CSV file and Kinopoisk identifiers stay on your device. When you submit entries for matching, the server receives each title, year, type and rating. It may query TMDB to find matches. Closing the window leaves the job on your server. You can cancel matching before confirming the import into your profile.
- **Trailers.** Without a key, Touch opens the title’s videos page on TMDB. Touch sends your saved key or token only to TMDB, along with the search language, media type and title ID. The external app receives a YouTube or TMDB link without your key or Torsher session data.
- **3D Movies on Quest.** While the section is visible, Touch requests the collection from your server and checks visible movies for sources one at a time. Your server may contact its configured indexers. Guests skip automatic searches. A profile-specific cache stores movie IDs, check times and format labels. Matches are reused for 24 hours and empty results for six hours. This cache excludes release names and links.
- **Android TV home screen.** If enabled, Touch TV shares titles, cover art and launch links with the TV provider and launcher. Continue watching also includes episode numbers, duration and playback position. Anyone using the TV may see them. Turn the features off under TV home & playback. The launcher manages manually saved cards and its own cache.
- **GitHub.** When you check for updates, Touch requests the list of releases from GitHub. If you choose to download an update, Touch saves the APK from GitHub in the app cache and verifies it. Android asks for confirmation before installing it. These requests do not include your server address, profile or watch history.

## Storage and deletion

The apps save server addresses and settings and cache artwork. The built-in WebView stores site data and cookies. The Android device log may contain the playback mode, timing measurements and counts of rendered and dropped frames. Touch does not upload this log.

Copy summary puts the app version and playback metrics on the system clipboard. The summary contains no title, playback position, server address or session information.

All profiles in the app share the TMDB key or token. Touch encrypts it using Android Keystore. To remove it, open Trailers · TMDB and delete the key.

The device stores account names, the selected account and the default sign-in preference for each server. Additional accounts use separate WebView storage for cookies and site data. Touch keeps local account names on your device. Theme, player settings, the TMDB key and the public artwork cache are shared.

Switching servers or accounts keeps your previous session. Anyone with access to the device can select a saved account. On a shared device, sign out of the control panel when you finish. Addresses and settings remain until you clear app data or uninstall the app. To remove all local data, clear the app’s storage in system settings. Clear each installed app separately.

Your original files and server data remain intact. Contact your server administrator about retention and deletion of viewing history, ratings, import jobs and logs. External services have their own retention and deletion policies.

## Contact

For privacy questions, [open an issue on GitHub](https://github.com/onedering/torsher-touch/issues/new). Issues are public. To request a private contact channel, leave out sensitive details. Never post server addresses, passwords, keys, pairing codes, logs or personal information.
