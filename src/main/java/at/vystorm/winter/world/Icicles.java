package at.vystorm.winter.world;

/**
 * Icicles under roof edges (1.34.0, Minecraft 26.4): pure rules. An icicle hangs from the roof edge above wind-blown
 * snow, only on some edge cells (a stable hash of the position, so the same cells get icicles after every restart),
 * longer in deep winter, and always leaves room for a player to walk under it.
 */
public final class Icicles {
    private Icicles() {}

    /** Free blocks an icicle always leaves between its tip and the snow below it. */
    public static final int HEADROOM = 2;

    /** Whether this roof-edge cell gets an icicle at all. */
    public static boolean chosen(int x, int y, int z, double share) {
        if (share <= 0) return false;
        if (share >= 1) return true;
        return unit(hash(x, y, z, 0x1C1C1E)) < share;
    }

    /**
     * Length in blocks (0 = none): grows from one block at {@code minStrength} to up to {@code maxLength} in full winter,
     * varied per position, never longer than the free height below the roof allows ({@code gap} free blocks between the
     * snow and the roof, {@link #HEADROOM} of which stay free).
     */
    public static int length(int x, int z, double strength, double minStrength, int maxLength, int gap) {
        if (strength < minStrength || strength <= 0) return 0;
        double grown = minStrength >= 1 ? 1 : (strength - minStrength) / (1 - minStrength);
        double variation = 0.5 + 0.5 * unit(hash(x, 0, z, 0x5EED));
        int length = 1 + (int)Math.floor(grown * variation * maxLength);
        return Math.max(0, Math.min(Math.min(length, maxLength), gap - HEADROOM));
    }

    /**
     * Thickness of segment {@code index} (0 = at the roof) of an icicle {@code length} blocks long, as vanilla shapes a
     * hanging speleothem: tip at the bottom, frustum above it, base at the roof, middle in between.
     */
    public static String thickness(int index, int length) {
        int fromTip = length - 1 - index;
        if (fromTip == 0) return "tip";
        if (fromTip == 1) return "frustum";
        if (index == 0) return "base";
        return "middle";
    }

    /** Block data of one hanging segment. */
    public static String data(int index, int length) {
        return "minecraft:icicle[attached=false,thickness=" + thickness(index, length) + ",vertical_direction=down,waterlogged=false]";
    }

    private static int hash(int x, int y, int z, int salt) {
        int h = salt;
        h = Integer.rotateLeft(h ^ x * 0x9E3779B1, 13) * 0x85EBCA6B;
        h = Integer.rotateLeft(h ^ y * 0xC2B2AE35, 15) * 0x27D4EB2F;
        h = Integer.rotateLeft(h ^ z * 0x165667B1, 11) * 0x9E3779B1;
        h ^= h >>> 16;
        return h;
    }

    private static double unit(int hash) {
        return (hash >>> 8) / (double)(1 << 24);
    }
}
