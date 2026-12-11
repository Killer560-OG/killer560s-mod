package com.killer560.hub.dvd;

import java.util.UUID;

/** One configured bouncing "DVD" box ({@link DvdConfig#entries()}); a plain mutable holder, since the tab edits fields on the
 *  live instance and saves after each change. */
public final class DvdEntry {

    public String id = UUID.randomUUID().toString();
    public String name = "DVD";
    public boolean enabled = true;
    public DvdContentType contentType = DvdContentType.TEXT;
    public String text = "DVD";
    public String gifFileName = "";
    /** Plain RGB hex, e.g. "FFFFFF" - no leading '#'. */
    public String textColorHex = "FFFFFF";
    public boolean backgroundEnabled = false;
    public float speedMultiplier = 1.0f;
    public int boxWidth = 160;
    public int boxHeight = 50;
    public float scale = 1.0f;
    /** What plays on a perfect corner hit: a game sound ({@code "builtin:" + com.killer560.hub.util.SoundChoice} name; Level Up for a new
     *  box), the file name of an audio file in the folder GIF Player's audio uses, or blank for no sound. */
    public String cornerHitSoundFile = DvdFeature.BUILTIN_PREFIX + "LEVEL_UP";
    /** Corner sound volume, 0..5. Above 1 the sound plays in layers, like Click Sounds: the sound engine clamps one sound's gain to 1. */
    public float cornerHitVolume = 1.0f;
    /** Shown on screen (not sent to chat) on a perfect corner hit. {name} is replaced with the gif's filename (GIF content) or
     *  this entry's own name (Text content). Blank = no text. */
    public String cornerHitText = "";
    public boolean changeColorOnCornerHit = false;
    public boolean changeColorOnWallHit = false;

    public int textColor() {
        try {
            return 0xFF000000 | Integer.parseInt(textColorHex, 16);
        } catch (Exception e) {
            return 0xFFFFFFFF;
        }
    }
}
