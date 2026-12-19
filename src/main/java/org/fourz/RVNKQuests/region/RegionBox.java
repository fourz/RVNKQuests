package org.fourz.RVNKQuests.region;

/**
 * A region's block box, inclusive on both corners (#2703). RVNKQuests' own copy of RVNKCore's
 * {@code Cuboid}, so the enter check and its tests hold no RVNKCore type.
 *
 * @param polygon true when the region is not a cuboid; the box is then its bounding box, so a
 *                player can be "inside" it in a corner the polygon does not cover
 */
public record RegionBox(int minX, int minY, int minZ, int maxX, int maxY, int maxZ, boolean polygon) {

    public RegionBox {
        if (minX > maxX) { int t = minX; minX = maxX; maxX = t; }
        if (minY > maxY) { int t = minY; minY = maxY; maxY = t; }
        if (minZ > maxZ) { int t = minZ; minZ = maxZ; maxZ = t; }
    }

    /** @return true when the block at x, y, z is inside the box (corners included) */
    public boolean contains(int x, int y, int z) {
        return x >= minX && x <= maxX && y >= minY && y <= maxY && z >= minZ && z <= maxZ;
    }

    @Override
    public String toString() {
        return minX + "," + minY + "," + minZ + " -> " + maxX + "," + maxY + "," + maxZ + (polygon ? " (bounding box)" : "");
    }
}
