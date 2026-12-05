package com.killer560.hub.supporters;

/**
 * Duck interface on every {@code AvatarRenderState}: {@code scale(...)} is not handed the entity, so the local-player
 * check is made at {@code extractRenderState} and carried on the state.
 * <p>
 * Must stay OUTSIDE the mixin package: a class in a mixin-owned package cannot be referenced directly and crashes at load.
 */
public interface CosmeticsStateMarker {
    boolean killer560smod$isLocalPlayer();

    void killer560smod$setLocalPlayer(boolean value);
}
