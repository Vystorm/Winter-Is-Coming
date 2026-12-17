package at.vystorm.winter.storage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/**
 * The positions winter changed, kept per chunk (1.24.2). One compact record per chunk lists its positions with the
 * original block, the block before the last change and the block that change sets. Only loaded chunks are held in
 * edits().memory; each chunk's record is stored inside the chunk itself ({@link Storage}, the chunk's persistent data), so the
 * record and the blocks are always saved together: a crash or rollback returns both to the same moment.
 *
 * <p>A position whose original block is back is removed. A position someone else changed (a player broke, placed or
 * replaced the block) is given up for good: it stays as a small "released" marker so the plugin never touches it again,
 * exactly like the released lines of the old journal.
 *
 * <p>Old journals ({@code blocks.jsonl}, up to 1.24.1) are moved chunk by chunk when the chunk loads, see
 * {@link LegacyJournal}. All methods run on the server thread.
 */
public final class TrackedBlocks {
    /** Internal part of this class, see {@link TrackedEdits}. */
    private final TrackedEdits editsPart = new TrackedEdits(this);
    TrackedEdits edits() { return editsPart; }
    /** Internal part of this class, see {@link TrackedFormat}. */
    private final TrackedFormat formatPart = new TrackedFormat(this);
    TrackedFormat format() { return formatPart; }
    public record Key(UUID world, int x, int y, int z) { }
    public record ChunkId(UUID world, int x, int z) {
        public static ChunkId of(Key key) {
            return new ChunkId(key.world(), key.x() >> 4, key.z() >> 4);
        }
    }
    /** A tracked position; {@code released} positions are never touched again. */
    public record Entry(Key key, String original, String previous, String expected, boolean released) {
        public boolean accepts(String blockData) {
            return !released && (same(expected, blockData) || same(previous, blockData));
        }
        public boolean winterBlock(String blockData) {
            return accepts(blockData) && !original.equals(blockData);
        }
    }
    /**
     * Blocks whose state vanilla changes by itself while they are still the plugin's (1.34.0, Minecraft 26.4): brittle
     * ice cracks (its {@code age} grows when something walks on it) and an icicle's shape follows its neighbours. Any
     * state of such a block counts as the same block.
     */
    static final java.util.List<String> LOOSE_STATES = java.util.List.of("minecraft:brittle_ice", "minecraft:icicle");

    /** Equal block data, or two states of the same {@link #LOOSE_STATES} block. */
    public static boolean same(String a, String b) {
        if (a.equals(b)) return true;
        for (String block : LOOSE_STATES)
            if (block(a, block) && block(b, block)) return true;
        return false;
    }

    private static boolean block(String data, String block) {
        return data.startsWith(block) && (data.length() == block.length() || data.charAt(block.length()) == '[');
    }

    /** One planned change; {@code release} gives the position up instead. */
    public record Request(Key key, String current, String next, boolean release) { }
    /** Where a chunk's record lives: the chunk's persistent data on a server, a map in tests. */
    public interface Storage {
        byte[] read(ChunkId chunk);
        /** {@code data == null} removes the record. */
        void write(ChunkId chunk, byte[] data);
    }
    /** The current block data at a position of a loaded chunk (used by the migration). */
    public interface Blocks {
        String at(int x, int y, int z);
    }
    /**
     * The cells of one chunk that a bulk edit wrote without block events (Core's BlocksEditedEvent, 1.27.0). States are
     * ids of the edit's own state table; {@link #text} turns one into block data text and is only asked for cells the
     * plugin has a record or a edits().memory for.
     */
    public interface EditedCells {
        UUID world();
        int chunkX();
        int chunkZ();
        /** The cells went back to their state before an earlier edit. */
        boolean undo();
        UUID edit();
        int size();
        int x(int i);
        int y(int i);
        int z(int i);
        int afterId(int i);
        String text(int stateId);
    }
    /** What {@link #edited} did: positions forgotten (original back), released, left to the next visit, tracked again. */
    public record EditOutcome(int forgotten, int released, int kept, int retracked) {
        public static final EditOutcome NONE = new EditOutcome(0, 0, 0, 0);
    }
    /** Positions per world that bulk edits took from the plugin and that an undo may give back (in edits().memory only). */
    public static final int EDIT_MEMORY_LIMIT = 100_000;
    /**
     * An edit tool writes a chunk's cells over several ticks and announces the chunk once all are written, so a visit
     * of the terrain pass may give a written position up (or forget it) before the event. A record given up or
     * forgotten within this time before the event counts as taken by the edit.
     */
    public static final long RECENT_RELEASE_NANOS = 60_000_000_000L;
    static final int RECENT_RELEASE_LIMIT = 65_536;

    static final int FORMAT = 1;
    private static final int ID_BITS = 21, ID_MASK = (1 << ID_BITS) - 1;
    static final long RELEASED = 1L << 63;

    /** Sorted positions of one chunk and their packed states. */
    static final class Records {
        int[] pos = new int[0];
        long[] val = new long[0];
        int n, active;
        /** Session in which old journal lines were merged into this chunk; null when the chunk never had any. */
        UUID migrated;
        /** The stored record could not be read: the chunk is left alone and the stored bytes are never overwritten. */
        boolean broken;
        int find(int p) {
            return Arrays.binarySearch(pos, 0, n, p);
        }
        void insert(int at, int p, long v) {
            if (n == pos.length) {
                int grown = Math.max(8, n + (n >> 1));
                pos = Arrays.copyOf(pos, grown);
                val = Arrays.copyOf(val, grown);
            }
            System.arraycopy(pos, at, pos, at + 1, n - at);
            System.arraycopy(val, at, val, at + 1, n - at);
            pos[at] = p;
            val[at] = v;
            n++;
        }
        void removeAt(int at) {
            System.arraycopy(pos, at + 1, pos, at, n - at - 1);
            System.arraycopy(val, at + 1, val, at, n - at - 1);
            n--;
            if (pos.length > 32 && n < pos.length / 4) {
                pos = Arrays.copyOf(pos, n * 2);
                val = Arrays.copyOf(val, n * 2);
            }
        }
    }

    private final Storage storage;
    private final LegacyJournal legacy;
    private final UUID session;
    final Consumer<String> warn;
    final List<String> palette = new ArrayList<>();
    private final Map<String, Integer> ids = new HashMap<>();
    final Map<ChunkId, Records> chunks = new HashMap<>();
    private final Set<ChunkId> damaged = new HashSet<>();
    public Set<ChunkId> damagedChunks() { return Set.copyOf(damaged); }
    final Set<ChunkId> dirty = new LinkedHashSet<>();
    int active, released, migratedPositions;

    /**
     * @param legacy  the old journal to migrate from, or null
     * @param session id of this server run (the same for a plugin reload in the same JVM); a chunk whose stored record
     *                carries another run's migration mark has been saved with it, so its old lines can go
     */
    public TrackedBlocks(Storage storage, LegacyJournal legacy, UUID session, Consumer<String> warn) {
        this.storage = storage;
        this.legacy = legacy;
        this.session = session;
        this.warn = warn == null ? message -> { } : warn;
    }

    // ---- palette ---------------------------------------------------------------------------------------------------
    int id(String state) {
        Integer known = ids.get(state);
        if (known != null) return known;
        if (palette.size() > ID_MASK) throw new IllegalStateException("Too many different block states tracked");
        palette.add(state);
        ids.put(state, palette.size() - 1);
        return palette.size() - 1;
    }
    static long pack(int original, int previous, int expected) {
        return original | (long)previous << ID_BITS | (long)expected << (2 * ID_BITS);
    }
    static int original(long v) { return (int)(v & ID_MASK); }
    static int previous(long v) { return (int)(v >>> ID_BITS & ID_MASK); }
    static int expected(long v) { return (int)(v >>> (2 * ID_BITS) & ID_MASK); }
    static boolean isReleased(long v) { return (v & RELEASED) != 0; }

    static int local(Key key) {
        return key.y() << 8 | (key.z() & 15) << 4 | key.x() & 15;
    }
    private static Key key(ChunkId chunk, int p) {
        return new Key(chunk.world(), (chunk.x() << 4) + (p & 15), p >> 8, (chunk.z() << 4) + (p >> 4 & 15));
    }
    private Entry entry(Key key, long v) {
        if (isReleased(v)) {
            String original = palette.get(original(v));
            return new Entry(key, original, original, original, true);
        }
        return new Entry(key, palette.get(original(v)), palette.get(previous(v)), palette.get(expected(v)), false);
    }

    // ---- chunk life cycle -------------------------------------------------------------------------------------------
    public boolean loaded(ChunkId chunk) {
        return chunks.containsKey(chunk);
    }
    /** Reads the chunk's record (and merges old journal lines for it); does nothing when it is already loaded. */
    public void load(ChunkId chunk, Blocks blocks) { load(chunk, blocks, chunk.world().toString()); }
    public void load(ChunkId chunk, Blocks blocks, String worldName) {
        if (chunks.containsKey(chunk)) return;
        Records r = new Records();
        byte[] data = storage.read(chunk);
        if (data == null) damaged.remove(chunk);
        if (data != null) {
            try {
                decode(data, r);
                damaged.remove(chunk);
            } catch (IOException | RuntimeException failure) {
                r = new Records();
                r.broken = true;
                if (damaged.add(chunk)) warn.accept("Winter record in " + worldName + " of chunk " + chunk.x() + "," + chunk.z() + " could not be read (" + failure.getMessage()
                        + "); the plugin leaves this chunk alone and keeps the stored data unchanged");
            }
        }
        chunks.put(chunk, r);
        count(r, +1);
        if (legacy != null && !r.broken && legacy.has(chunk)) {
            if (r.migrated == null) {
                merge(chunk, r, blocks);
                r.migrated = session;
                dirty.add(chunk);
            } else if (!r.migrated.equals(session)) {
                // This record was read back from the saved chunk in a later run: the merge is saved with the world.
                legacy.drop(chunk);
            }
        }
        commit();
    }
    private void merge(ChunkId chunk, Records r, Blocks blocks) {
        for (LegacyJournal.Line line : legacy.lines(chunk)) {
            Key key = line.key();
            int p = local(key);
            int at = r.find(p);
            if (at >= 0) continue;
            if (line.released()) {
                r.insert(-at - 1, p, RELEASED | id(line.original()));
                released++;
                continue;
            }
            String current = blocks.at(key.x(), key.y(), key.z());
            // The old journal may be several changes ahead of the saved world; its history names every state it made.
            if (current == null || current.equals(line.original()) || !line.accepts(current)) continue;
            int c = id(current);
            r.insert(-at - 1, p, pack(id(line.original()), c, c));
            r.active++;
            active++;
            migratedPositions++;
        }
    }
    /** Writes the chunk's record if it changed and forgets the chunk. */
    public void unload(ChunkId chunk) {
        if (dirty.remove(chunk)) write(chunk);
        Records r = chunks.remove(chunk);
        if (r != null) count(r, -1);
    }
    public void unloadWorld(UUID world) {
        for (ChunkId chunk : List.copyOf(chunks.keySet())) if (chunk.world().equals(world)) unload(chunk);
    }
    private void count(Records r, int sign) {
        active += sign * r.active;
        released += sign * (r.n - r.active);
    }

    // ---- queries ----------------------------------------------------------------------------------------------------
    public Entry get(Key key) {
        Records r = chunks.get(ChunkId.of(key));
        if (r == null) return null;
        int at = r.find(local(key));
        return at < 0 ? null : entry(key, r.val[at]);
    }
    /** Positions whose original block still has to come back (loaded chunks). */
    public int size() {
        return active;
    }
    /** All records held in edits().memory, given-up positions included. */
    public int held() {
        return active + released;
    }
    public int loadedChunks() {
        return chunks.size();
    }
    /** Old journal positions still waiting for their chunk. */
    public int legacyPending() {
        return legacy == null ? 0 : legacy.size();
    }
    /** Old journal positions moved into chunk records in this run. */
    public int migrated() {
        return migratedPositions;
    }
    /** Loaded chunks with at least one tracked position. */
    public List<ChunkId> chunksWithRecords() {
        List<ChunkId> out = new ArrayList<>();
        for (var e : chunks.entrySet()) if (e.getValue().n > 0) out.add(e.getKey());
        return out;
    }
    public int count(ChunkId chunk) {
        Records r = chunks.get(chunk);
        return r == null ? 0 : r.n;
    }
    /** Positions of a loaded chunk whose original still has to come back (given-up markers not counted). */
    public int active(ChunkId chunk) {
        Records r = chunks.get(chunk);
        return r == null ? 0 : r.active;
    }
    /**
     * Index of the first record at or after {@code from} (wrapping round once) that is not a given-up marker, -1 when
     * the chunk has none. The terrain pass walks with it, so given-up markers cost no visit (1.27.0).
     */
    public int nextActive(ChunkId chunk, int from) {
        Records r = chunks.get(chunk);
        if (r == null || r.active == 0 || r.n == 0) return -1;
        int start = Math.floorMod(from, r.n);
        for (int i = 0; i < r.n; i++) {
            int at = start + i < r.n ? start + i : start + i - r.n;
            if (!isReleased(r.val[at])) return at;
        }
        return -1;
    }
    public Key keyAt(ChunkId chunk, int index) {
        Records r = chunks.get(chunk);
        return r == null || index < 0 || index >= r.n ? null : key(chunk, r.pos[index]);
    }

    // ---- changes ----------------------------------------------------------------------------------------------------
    /** Records a planned change and stores it; null when the position is not the plugin's to change. */
    public Entry intent(Key key, String current, String next) {
        Entry out = change(key, current, next);
        commit();
        return out;
    }
    /** Several changes, stored together. Each result is the new entry or null (refused, or a release). */
    public List<Entry> apply(List<Request> requests) {
        List<Entry> out = new ArrayList<>(requests.size());
        for (Request r : requests) {
            if (r.release()) {
                releaseOne(r.key());
                out.add(null);
            } else out.add(change(r.key(), r.current(), r.next()));
        }
        commit();
        return out;
    }
    private Entry change(Key key, String current, String next) {
        ChunkId chunk = ChunkId.of(key);
        Records r = chunks.get(chunk);
        if (r == null || r.broken) return null;
        int p = local(key), at = r.find(p);
        int original;
        if (at >= 0) {
            long v = r.val[at];
            if (isReleased(v) || !entry(key, v).accepts(current)) return null;
            original = original(v);
        } else original = id(current);
        long v = pack(original, id(current), id(next));
        if (at >= 0) r.val[at] = v;
        else {
            r.insert(-at - 1, p, v);
            r.active++;
            active++;
        }
        dirty.add(chunk);
        return entry(key, v);
    }
    /** Gives a position up for good (someone else changed it). */
    public void release(Key key) {
        releaseOne(key);
        commit();
    }
    private void releaseOne(Key key) {
        ChunkId chunk = ChunkId.of(key);
        Records r = chunks.get(chunk);
        if (r == null || r.broken) return;
        int at = r.find(local(key));
        if (at < 0 || isReleased(r.val[at])) return;
        recent(key, chunk, r.val[at]);
        r.val[at] = RELEASED | original(r.val[at]);
        r.active--;
        active--;
        released++;
        dirty.add(chunk);
    }
    /** The original block is back: the position is removed (stored with the next {@link #commit}). */
    public void forget(Key key) {
        ChunkId chunk = ChunkId.of(key);
        Records r = chunks.get(chunk);
        if (r == null || r.broken) return;
        int at = r.find(local(key));
        if (at < 0 || isReleased(r.val[at])) return;
        recent(key, chunk, r.val[at]);
        r.removeAt(at);
        r.active--;
        active--;
        dirty.add(chunk);
    }

    public int remembered() { return edits().remembered(); }

    /** Records given up or forgotten lately, per chunk: position -> {value, time}; oldest out over the limit. */
    final Map<ChunkId, Map<Integer, long[]>> recent = new HashMap<>();
    private final ArrayDeque<Object[]> recentOrder = new ArrayDeque<>();
    int recentSize;
    java.util.function.LongSupplier clock = System::nanoTime;

    /** The clock of {@link #RECENT_RELEASE_NANOS} (tests). */
    public void clock(java.util.function.LongSupplier value) {
        clock = Objects.requireNonNull(value, "value");
    }
    private long recentSeq;
    void recent(Key key, ChunkId chunk, long val) {
        int p = local(key);
        long seq = ++recentSeq;
        long[] before = recent.computeIfAbsent(chunk, c -> new HashMap<>()).put(p, new long[]{val, clock.getAsLong(), seq});
        if (before == null) recentSize++;
        recentOrder.addLast(new Object[]{chunk, p, seq});
        // over the limit the oldest go first; an order entry whose position was taken or renewed since only goes
        while (recentOrder.size() > RECENT_RELEASE_LIMIT) {
            Object[] old = recentOrder.pollFirst();
            Map<Integer, long[]> m = recent.get((ChunkId) old[0]);
            long[] v = m == null ? null : m.get((Integer) old[1]);
            if (v == null || v[2] != (Long) old[2]) continue;
            m.remove((Integer) old[1]);
            recentSize--;
            if (m.isEmpty()) recent.remove((ChunkId) old[0]);
        }
    }

    public EditOutcome edited(EditedCells cells) { return edits().edited(cells); }
    /** The plugin's palette id of an edit state, -1 when the plugin never tracked that state (it then matches nothing). */
    int palette(Map<Integer, Integer> cache, EditedCells cells, int stateId) {
        Integer known = cache.get(stateId);
        if (known != null) return known;
        Integer id = ids.get(cells.text(stateId));
        int out = id == null ? -1 : id;
        cache.put(stateId, out);
        return out;
    }

    /** Stores every changed chunk record. */
    public void commit() {
        if (dirty.isEmpty()) return;
        List<ChunkId> changed = List.copyOf(dirty);
        dirty.clear();
        for (ChunkId chunk : changed) write(chunk);
    }
    private void write(ChunkId chunk) {
        Records r = chunks.get(chunk);
        if (r == null || r.broken) return;
        // The migration mark stays with the chunk: it keeps a later run from merging the same old lines twice.
        boolean marked = r.migrated != null;
        storage.write(chunk, r.n == 0 && !marked ? null : encode(r, marked));
    }

    byte[] encode(Records r, boolean marked) { return format().encode(r, marked); }
    void decode(byte[] data, Records r) throws IOException { format().decode(data, r); }
}
