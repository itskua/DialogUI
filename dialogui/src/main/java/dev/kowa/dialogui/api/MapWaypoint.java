package dev.kowa.dialogui.api;

import org.bukkit.Location;

import java.util.Objects;

/**
 * Immutable marker rendered on {@code type: map_view} world maps.
 * Register globally via {@link DialogEngine#addWaypoint(MapWaypoint)} or remove via
 * {@link DialogEngine#removeWaypoint(String)}.
 */
public final class MapWaypoint {

    private final String id;
    private final String world;
    private final double x;
    private final double y;
    private final double z;
    private final String icon;
    private final int colorRgb;
    private final String label;
    private final String hoverText;
    private final String action;

    private MapWaypoint(Builder b) {
        this.id = b.id;
        this.world = b.world;
        this.x = b.x;
        this.y = b.y;
        this.z = b.z;
        this.icon = b.icon;
        this.colorRgb = b.colorRgb & 0xFFFFFF;
        this.label = b.label;
        this.hoverText = b.hoverText;
        this.action = b.action;
    }

    public String id() { return id; }
    public String world() { return world; }
    public double x() { return x; }
    public double y() { return y; }
    public double z() { return z; }
    public String icon() { return icon; }
    public int colorRgb() { return colorRgb; }
    public String label() { return label; }
    public String hoverText() { return hoverText; }
    public String action() { return action; }

    public static Builder builder(String id, Location location) {
        Objects.requireNonNull(location, "location");
        String worldName = location.getWorld() != null ? location.getWorld().getName() : "world";
        return new Builder(id, worldName, location.getX(), location.getY(), location.getZ());
    }

    public static Builder builder(String id, String world, double x, double z) {
        return new Builder(id, world, x, 64.0d, z);
    }

    public static final class Builder {
        private final String id;
        private String world;
        private double x;
        private double y;
        private double z;
        private String icon = "ico_pin";
        private int colorRgb = 0xF5C451;
        private String label;
        private String hoverText;
        private String action;

        private Builder(String id, String world, double x, double y, double z) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("MapWaypoint id must not be blank");
            this.id = id.trim();
            this.world = (world == null || world.isBlank()) ? "world" : world.trim();
            this.x = x;
            this.y = y;
            this.z = z;
        }

        public Builder world(String world) {
            if (world != null && !world.isBlank()) this.world = world.trim();
            return this;
        }

        public Builder coords(double x, double z) {
            this.x = x;
            this.z = z;
            return this;
        }

        public Builder coords(double x, double y, double z) {
            this.x = x;
            this.y = y;
            this.z = z;
            return this;
        }

        public Builder icon(String spriteId) {
            if (spriteId != null && !spriteId.isBlank()) this.icon = spriteId.trim();
            return this;
        }

        public Builder color(int rgb) {
            this.colorRgb = rgb & 0xFFFFFF;
            return this;
        }

        public Builder color(String hex) {
            if (hex != null && !hex.isBlank()) {
                String clean = hex.trim();
                if (clean.startsWith("#")) clean = clean.substring(1);
                else if (clean.startsWith("0x") || clean.startsWith("0X")) clean = clean.substring(2);
                try { this.colorRgb = Integer.parseInt(clean, 16) & 0xFFFFFF; }
                catch (NumberFormatException ignored) {}
            }
            return this;
        }

        public Builder label(String label) {
            this.label = (label == null || label.isBlank()) ? null : label;
            return this;
        }

        public Builder hoverText(String hoverText) {
            this.hoverText = (hoverText == null || hoverText.isBlank()) ? null : hoverText;
            return this;
        }

        public Builder action(String action) {
            this.action = (action == null || action.isBlank()) ? null : action;
            return this;
        }

        public MapWaypoint build() {
            return new MapWaypoint(this);
        }
    }
}
