package com.killer560.hub.spotify;

/**
 * What Spotify is doing right now.
 *
 * @param kind       a song, an advert, or nothing
 * @param artist     the performer, or "" when the source cannot separate it from the title
 * @param title      the track title - blank unless {@code kind} is {@link Kind#TRACK}
 * @param positionMs always null here (the window title has no clock); the position comes from {@link SpotifyMediaSession}
 */
public record NowPlaying(Kind kind, String artist, String title, Long positionMs) {
    public NowPlaying {
        artist = com.killer560.hub.util.HtmlEntities.decode(artist);
        title = com.killer560.hub.util.HtmlEntities.decode(title);
    }


    public enum Kind {
        TRACK,
        /** Spotify Free puts "Advertisement" in the window title. */
        AD,
        /** Paused, closed, or between tracks: the lyric clock stops. */
        PAUSED,
    }

    public static NowPlaying track(String artist, String title) { return new NowPlaying(Kind.TRACK, artist, title, null); }

    public static NowPlaying ad() { return new NowPlaying(Kind.AD, "", "", null); }

    public static NowPlaying paused() { return new NowPlaying(Kind.PAUSED, "", "", null); }

    /** The key a track change is detected on. Artist and title together, because titles repeat. */
    public String key() { return kind + "|||" + artist + "|||" + title; }
}
