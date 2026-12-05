package com.killer560.hub.mining.chmap;

/**
 * One structure found in the current lobby, and the box it has been seen to occupy so far. The box GROWS: the first
 * observation is a point and each later one widens it. {@code source} marks a cheat-scanner find so a shared find never
 * passes a scan off as something walked into (see {@link ChDiscovery}).
 */
public final class ChFind {

    public enum Source {
        /** He stood in it. The only thing the legit map ever produces. */
        VISITED,
        /** The cheat map's scanner saw it from outside. */
        SCANNED,
        /** Another player running this mod sent it over the relay. */
        SHARED,
    }

    public final ChStructure structure;
    public Source source;

    public double minX;
    public double minY;
    public double minZ;
    public double maxX;
    public double maxY;
    public double maxZ;

    /** Who found it, for a shared find. Empty for his own. A UUID, never an IGN - names change. */
    public String fromUuid = "";

    public ChFind(ChStructure structure, Source source, double x, double y, double z) {
        this.structure = structure;
        this.source = source;
        this.minX = this.maxX = x;
        this.minY = this.maxY = y;
        this.minZ = this.maxZ = z;
    }

    /** Widens the known box to include this position; true if it grew. */
    public boolean include(double x, double y, double z) {
        boolean grew = x < minX || y < minY || z < minZ || x > maxX || y > maxY || z > maxZ;
        minX = Math.min(minX, x);
        minY = Math.min(minY, y);
        minZ = Math.min(minZ, z);
        maxX = Math.max(maxX, x);
        maxY = Math.max(maxY, y);
        maxZ = Math.max(maxZ, z);
        return grew;
    }

    /** Widens to include everything another find knows. Used when a shared find arrives for a known place. */
    public void include(ChFind other) {
        include(other.minX, other.minY, other.minZ);
        include(other.maxX, other.maxY, other.maxZ);
    }

    public double centreX() {
        return (minX + maxX) / 2;
    }

    public double centreY() {
        return (minY + maxY) / 2;
    }

    public double centreZ() {
        return (minZ + maxZ) / 2;
    }

    /** Whether this is more than a single point: a one-point find gets a waypoint, not an outline. */
    public boolean hasExtent() {
        return maxX - minX >= 1 || maxZ - minZ >= 1;
    }
}
