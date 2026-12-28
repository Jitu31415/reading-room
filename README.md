<div align="center">

<img src="docs/img/icon.svg" width="96" alt="Reading Room app icon">

# Reading Room

**Everything you follow, in one quiet app.**

Made for students: papers, blogs, newspapers, Substack and YouTube lectures, together on your Android phone.<br>
No account, no ads, no tracking. Free and open source.

[**Download for Android**](https://github.com/Jitu31415/reading-room/releases/latest/download/ReadingRoom.apk) &nbsp;·&nbsp; [Website](https://jitu31415.github.io/reading-room/) &nbsp;·&nbsp; [How it compares](https://jitu31415.github.io/reading-room/#compare) &nbsp;·&nbsp; [What's new](https://github.com/Jitu31415/reading-room/releases/latest)

<img src="docs/img/home.webp" width="24%" alt="Home screen with unread counts for News, Library, Substack and YouTube"> <img src="docs/img/library.webp" width="24%" alt="Library screen listing new blog posts"> <img src="docs/img/youtube.webp" width="24%" alt="YouTube screen listing the newest educational videos"> <img src="docs/img/dark.webp" width="24%" alt="Library in the dark theme">

</div>

## One place for all of it

- **Read without the clutter.** Open an article as clean text, in light, sepia or dark, at the size you like.
- **Keep up with research.** New papers from arXiv, Nature and open water-science journals sit beside the blogs you love.
- **Watch what's worth watching.** Your chosen YouTube channels, newest first, with Shorts filtered out.
- **Listen with the screen off.** Turn on audio only, and lectures and podcasts keep playing in the background.
- **Turn playlists into courses.** Add a YouTube playlist, work through its lessons, and see how far you've come.
- **Stay focused.** No notifications about new posts. They wait until you open the app.
- **Find it again.** Save anything, search your whole library, and look back through your watch history.
- **Sync over your own Wi-Fi.** Copy sources and saved items between your Android devices, and tick exactly what goes across.
- **Keep a backup.** Save your sources and saved items as one JSON file, and restore them whenever you like.

## Yours, on your phone

There's no sign-up and no Reading Room server. Your library, saved items and progress are stored on your phone, and the
app fetches directly from the sources you choose. Add or remove any feed, Substack or YouTube channel in Settings.

Using two devices? Put them on the same Wi-Fi and open **Settings → Wi-Fi sync** on both. They connect directly and the
transfer is encrypted. It runs only when you start it, and it never removes anything.

Changing phones? **Settings → Backup** saves your sources and saved items, with their text, to a file you keep.

## Get it in a minute

1. On your phone, [download the APK](https://github.com/Jitu31415/reading-room/releases/latest/download/ReadingRoom.apk).
2. Open it and allow the install when Android asks. Play Protect may offer to scan it first.
3. Tap **Sync now**, and your reading room fills up.

After that it finds its own updates. Needs Android 8.0 or newer.

## Good to know

Reading Room is an independent project. It isn't made or endorsed by YouTube, Substack or any publication it can read. It
gets YouTube videos through [NewPipeExtractor](https://github.com/TeamNewPipe/NewPipeExtractor) rather than YouTube's own
API, which YouTube's terms don't allow, and YouTube sometimes blocks a video. When that happens the app switches to
YouTube's own player.

## For developers

Kotlin, Jetpack Compose, Room and Media3. Building, releasing and how it all fits together are in the
[developer notes](DEVELOPMENT.md). Found a problem? [Open an issue](https://github.com/Jitu31415/reading-room/issues).

The code is under the [MIT License](LICENSE). The APK includes NewPipeExtractor, so the APK as a whole is distributed
under GPL-3.0.
