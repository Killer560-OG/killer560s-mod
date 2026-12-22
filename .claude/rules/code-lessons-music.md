---
paths:
  - "src/main/java/com/killer560/hub/spotify/**"
  - "src/main/java/com/killer560/hub/gifplayer/**"
  - "src/main/java/com/killer560/hub/voicetotext/**"
---

# Code lessons: music (split from code-lessons.md, 2026-11-30)

- My Lyrics In F5 never showed for killer560 (2026-11-03) because his config has Play As Mob on: `MobSkinRender.dress` builds the mob's render state from the player's and copied Song Tag's song line but not the lyric line, so his F5 showed the song and no lyric while the log said "drawn" (that line logs the CHOICE, in `lyricFor`). Fixed by copying every `SongTagState` field; testkit 1103-f5-lyric-pixels measures the lyric's pixels as player and as snow golem. Before debugging a render bug from his report, read his instance's config for state-swapping features (Play As Mob, sizes, F1), and assert on pixels, not on submit counters: 2843/2852 counted submits on the player form only and passed throughout.
- Spotify lyric timing (spotreal-1106, measured with the real app): Windows' media-session position (reading + time since
  LastUpdatedTime) matches the SOUND within about 70 ms (WASAPI loopback, killer560s-mod-logs/spotreal/audiolat2.py), so
  there is no constant latency to add. The error was the lyrics VERSION: lrclib's listing closest to Spotify's length was a
  hand sync off -0.8..+1.0 s, while 17 others agreed within 50 ms; `LyricsEngine.consensus` now picks the listing whose
  lines agree with the others. And after a seek or a skip Spotify sends a second reading when the sound starts (50-200 ms
  later); it is taken exactly now (`resyncPending = jump`), else the clock ran ~106 ms ahead until two more readings, 9 s.
  Testkit 2871 checks every frame against the real app (TESTKIT_REAL_SPOTIFY=1).
- Spotify lyrics misses and timing (spotify1108, killer560's Doc: "isnt picking up lyrics for some songs and the timing is still off ... awhile ago it was reading the output from my speakers"). The mod NEVER timed lyrics from the speakers: git history has the window-title stopwatch (9-30), Windows' media-session position (10-20), the median drift filter and Kugou KRC word times (10-27); the only loopback use was the 11-06 test tool audiolat2.py. Kugou's lyrics KEYWORD search (`lyrics.kugou.com/search?keyword=`) lists only its better-known songs (Succubus, Believer: 10 candidates; every song in his 11-05..11-08 log: 0, "no version within 2.0 s"), while `mobilecdn.kugou.com/api/v3/search/song` finds them and `lyrics.kugou.com/search?hash=<hash>` lists their lyrics (`KugouLyrics.byHash`; singers there are joined with "、"). Recorded on the loopback against vocal onsets (killer560s-mod-logs/spotify1108/vocal.py) lrclib's agreed lines sat 60 ms from the vocals where Kugou's ran 480 ms late, so Kugou's words are shifted onto lrclib's chosen lines (`LyricsEngine.onto`). Audio-based sync was not built: loopback taps the mixer before the device buffer (blind to Bluetooth/DAC latency), the media-session model already matches the sound within ~70 ms (11-06), and onset matching aliased on beat-heavy songs (Niewazne: +660 vs -600 ms, peak/mean 1.3). Five of his songs have no synced lyrics on lrclib, Kugou or NetEase at all. Testkit 2872 (offline fakes, `LyricsEngine.testLrclib`) and 2873 (TESTKIT_REAL_NET=1, his 13 songs).
- YouTube lyrics (ytlyrics-1108, killer560 11-06): the title cleaning and the title-only/free-text lrclib fallbacks already existed (spotify1108, `LyricsEngine.lookupNames`/`lookUp`); what was left was a bare "ft. X" / "Lyric Video" / "Official Audio" tail (`VIDEO_TAIL`) and that a fully answered empty search was asked again on every replay (`Fetched.MISS` is cached; an unreachable lrclib is not). Testkit 2874-hx-yt-lyrics-names-1108 (session `100-hx-session:,2874-hx-yt-lyrics`).

## Moved from CLAUDE.md, 2026-12-22 (claudemd-condense-1222)

- A `try { ... } catch { }` around a PowerShell helper step hides a binding failure for good: the Spotify cover never showed
  because `AsStreamForRead` could not take a WinRT COM object (2026-11-01, docs/LESSONS.md). Run a helper script's step outside
  the game against a real or file-backed input before trusting it.
