package com.killer560.hub.spotify;

import net.minecraft.network.chat.Component;

/**
 * Duck interface {@code spotify.mixin.SongTagStateMixin} adds to every {@code EntityRenderState}: the song line to draw
 * above the nametag, set at {@code AvatarRenderer.extractRenderState}'s TAIL and read at the name tag submit. On
 * {@code EntityRenderState} so Play as Mob's stand-in carries it: {@code MobSkinRender.dress} copies EVERY field here, so
 * a new field must be copied there too. Outside the mixin package, which cannot be referenced.
 */
public interface SongTagState {
    Component killer560smod$songTag();

    void killer560smod$setSongTag(Component tag);

    Component killer560smod$lyricTag();

    void killer560smod$setLyricTag(Component tag);
}
