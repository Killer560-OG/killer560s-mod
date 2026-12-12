package com.killer560.hub.shareextra;

import com.google.gson.JsonObject;

/**
 * One kind of data Share Extra Data can send, registered by the feature that holds it ({@link ShareExtra#register}). The
 * feature calls {@link ShareExtra#offer} at a moment it already runs; {@link #collect} is called only while a signed wish
 * asks for this collector, and only COPIES what the feature already holds: no scan, no world read, no file read.
 */
public interface ShareCollector {

    /** The name a wish asks for ("dungeon-map", "diagnostic:autoterms"). */
    String id();

    /** Copies the data into {@code sink}, on the calling thread; packing and upload happen on the worker. */
    void collect(Sink sink);

    /** Where a collector puts its items; never blocks (a full queue drops the item). */
    interface Sink {
        void add(JsonObject item);
    }
}
