package com.planetstudios.essentials.config;

/** Local named coordinate marker. It never grants teleport or server-side authority. */
public final class Waypoint {
    public String dimension = "minecraft:overworld";
    public int x;
    public int y;
    public int z;

    public Waypoint() {}

    public Waypoint(String dimension, int x, int y, int z) {
        this.dimension = dimension;
        this.x = x;
        this.y = y;
        this.z = z;
        validate();
    }

    public void validate() {
        if (dimension == null || dimension.length() > 128
                || !dimension.matches("[a-z0-9_.-]+:[a-z0-9_./-]+")
                || dimension.contains("..") || dimension.contains("//")) {
            dimension = "minecraft:overworld";
        }
        x = Math.max(-30_000_000, Math.min(30_000_000, x));
        y = Math.max(-2048, Math.min(2048, y));
        z = Math.max(-30_000_000, Math.min(30_000_000, z));
    }
}
