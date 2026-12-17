package at.vystorm.winter.storage;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.*;
import java.util.function.Consumer;
import java.util.zip.CRC32;

/** Bulk edits (1.27.0) on the chunk records: which positions an edit forgets, gives up or keeps, and the records it took, remembered for its undo. Server thread only (like {@link TrackedBlocks}). */
final class TrackedEdits {
    private final TrackedBlocks b;

    TrackedEdits(TrackedBlocks b) { this.b = b; }

    // ---- bulk edits (1.27.0) ------------------------------------------------------------------------------------------
    /** A position's record before a bulk edit took it, kept for the undo of that edit. */
    private record Former(long val, UUID edit) { }
    /** One edit's remembered positions, in the order they were added. */
    private static final class EditList {
        final List<TrackedBlocks.ChunkId> chunks = new ArrayList<>();
        final List<int[]> positions = new ArrayList<>();
        /** Positions of this list still remembered for this edit; the list goes when it reaches 0. */
        int live;
    }

    final Map<TrackedBlocks.ChunkId, Map<Integer, Former>> memory = new HashMap<>();

    /** Per world: the edits with remembered positions, oldest first. */
    private final Map<UUID, LinkedHashMap<UUID, EditList>> memoryEdits = new HashMap<>();

    private final Map<UUID, Integer> memorySize = new HashMap<>();

    private final Set<UUID> memoryWarned = new HashSet<>();

    private int rememberedTotal;

    /** Positions taken by bulk edits that an undo may still give back to the plugin. */
    public int remembered() {
        return rememberedTotal;
    }

    /**
     * A bulk edit wrote cells of one loaded chunk without block events. Treated like a player's block place or break:
     * <ul>
     *   <li>the original block is back: the position is forgotten;</li>
     *   <li>a new edit (not an undo) wrote a block the record accepts as the plugin's (the same snow, the same ice):
     *       the position is given up, so the thaw never takes the player's block away;</li>
     *   <li>any other block: left to the next visit of the terrain pass, which gives the position up as today.</li>
     * </ul>
     * The record a new edit took is remembered (at most {@link #EDIT_MEMORY_LIMIT} positions per world, oldest edit
     * first out). An undo that brings back exactly the block the record expected (or the one before) tracks the
     * position again with that record, so the thaw restores the original. Positions given up before the edit stay
     * given up. The chunk record is stored once at the end. Cost: nothing for a chunk without records or memory,
     * otherwise one binary search per cell.
     */
    public TrackedBlocks.EditOutcome edited(TrackedBlocks.EditedCells cells) {
        TrackedBlocks.ChunkId chunk = new TrackedBlocks.ChunkId(cells.world(), cells.chunkX(), cells.chunkZ());
        TrackedBlocks.Records r = b.chunks.get(chunk);
        if (r == null || r.broken) return TrackedBlocks.EditOutcome.NONE;
        Map<Integer, Former> remembered = memory.get(chunk);
        boolean undo = cells.undo();
        // records the terrain pass gave up or forgot in this chunk shortly before the event (written cells, see RECENT_RELEASE_NANOS)
        Map<Integer, long[]> lately = undo ? null : b.recent.get(chunk);
        if (r.n == 0 && remembered == null && lately == null) return TrackedBlocks.EditOutcome.NONE;
        if (undo ? remembered == null : r.active == 0 && lately == null) return TrackedBlocks.EditOutcome.NONE;
        long now = b.clock.getAsLong();
        Map<Integer, Integer> palette = new HashMap<>();
        int forgotten = 0, releasedNow = 0, kept = 0, retracked = 0;
        int[] took = undo ? null : new int[Math.min(cells.size(), Math.max(r.active, 1))];
        long[] tookVal = undo ? null : new long[took.length];
        int took_n = 0;
        boolean changed = false;
        for (int i = 0, size = cells.size(); i < size; i++) {
            int p = cells.y(i) << 8 | (cells.z(i) & 15) << 4 | cells.x(i) & 15;
            if (undo) {
                Former former = remembered == null ? null : remembered.get(p);
                if (former != null) {
                    int after = b.palette(palette, cells, cells.afterId(i));
                    long fv = former.val();
                    if (after >= 0 && after != TrackedBlocks.original(fv) && (after == TrackedBlocks.expected(fv) || after == TrackedBlocks.previous(fv))) {
                        int at = r.find(p);
                        if (at < 0) {
                            r.insert(-at - 1, p, fv);
                            r.active++;
                            b.active++;
                            changed = true;
                        } else if (TrackedBlocks.isReleased(r.val[at])) {
                            r.val[at] = fv;
                            r.active++;
                            b.active++;
                            b.released--;
                            changed = true;
                        }
                        remembered.remove(p);
                        memoryRemoved(chunk, 1);
                        listLost(chunk.world(), former.edit(), 1);
                        retracked++;
                        continue;
                    }
                }
                continue;
            }
            if (r.active == 0 && lately == null) break;
            int at = r.find(p);
            if (at < 0 || TrackedBlocks.isReleased(r.val[at])) {
                long[] gone = lately == null ? null : lately.remove(p);
                if (gone != null) {
                    b.recentSize--;
                    // given up or forgotten by a visit after this edit wrote the cell: the edit took it
                    if (now - gone[1] <= TrackedBlocks.RECENT_RELEASE_NANOS) {
                        if (took_n == took.length) {
                            took = Arrays.copyOf(took, took.length * 2);
                            tookVal = Arrays.copyOf(tookVal, took.length);
                        }
                        took[took_n] = p;
                        tookVal[took_n++] = gone[0];
                    }
                }
                continue;
            }
            long v = r.val[at];
            int after = b.palette(palette, cells, cells.afterId(i));
            if (took_n == took.length) {
                took = Arrays.copyOf(took, took.length * 2);
                tookVal = Arrays.copyOf(tookVal, took.length);
            }
            took[took_n] = p;
            tookVal[took_n++] = v;
            if (after == TrackedBlocks.original(v)) {
                r.removeAt(at);
                r.active--;
                b.active--;
                forgotten++;
                changed = true;
            } else if (after >= 0 && (after == TrackedBlocks.expected(v) || after == TrackedBlocks.previous(v))) {
                r.val[at] = TrackedBlocks.RELEASED | TrackedBlocks.original(v);
                r.active--;
                b.active--;
                b.released++;
                releasedNow++;
                changed = true;
            } else kept++;
        }
        if (lately != null && lately.isEmpty()) b.recent.remove(chunk);
        if (took_n > 0) remember(chunk, cells.edit(), Arrays.copyOf(took, took_n), Arrays.copyOf(tookVal, took_n));
        if (changed) {
            b.dirty.add(chunk);
            b.commit();
        }
        return new TrackedBlocks.EditOutcome(forgotten, releasedNow, kept, retracked);
    }

    private void remember(TrackedBlocks.ChunkId chunk, UUID edit, int[] positions, long[] values) {
        Map<Integer, Former> byPos = memory.computeIfAbsent(chunk, c -> new HashMap<>());
        LinkedHashMap<UUID, EditList> edits = memoryEdits.computeIfAbsent(chunk.world(), w -> new LinkedHashMap<>());
        EditList list = edits.computeIfAbsent(edit, e -> new EditList());
        list.chunks.add(chunk);
        list.positions.add(positions);
        int added = 0;
        for (int i = 0; i < positions.length; i++) {
            Former before = byPos.put(positions[i], new Former(values[i], edit));
            list.live++;
            if (before == null) added++;
            else listLost(chunk.world(), before.edit(), 1);
        }
        int size = memorySize.merge(chunk.world(), added, Integer::sum);
        rememberedTotal += added;
        // Over the limit: the oldest edits go first, whole; the newest edit always stays.
        while (size > TrackedBlocks.EDIT_MEMORY_LIMIT && edits.size() > 1) {
            UUID oldest = edits.keySet().iterator().next();
            EditList gone = edits.remove(oldest);
            for (int c = 0; c < gone.chunks.size(); c++) {
                TrackedBlocks.ChunkId at = gone.chunks.get(c);
                Map<Integer, Former> m = memory.get(at);
                if (m == null) continue;
                int dropped = 0;
                for (int p : gone.positions.get(c)) {
                    Former f = m.get(p);
                    if (f != null && f.edit().equals(oldest)) {
                        m.remove(p);
                        dropped++;
                    }
                }
                memoryRemoved(at, dropped);
            }
            size = memorySize.getOrDefault(chunk.world(), 0);
            if (memoryWarned.add(chunk.world()))
                b.warn.accept("Winter remembers the snow of at most " + TrackedBlocks.EDIT_MEMORY_LIMIT + " positions per world that bulk edits"
                        + " replaced; the oldest edit was forgotten, so undoing it brings back snow that does not thaw");
        }
    }

    /** {@code count} positions of an edit's list are no longer remembered for it; an empty list is removed. */
    private void listLost(UUID world, UUID edit, int count) {
        LinkedHashMap<UUID, EditList> edits = memoryEdits.get(world);
        EditList list = edits == null ? null : edits.get(edit);
        if (list == null) return;
        list.live -= count;
        if (list.live <= 0) {
            edits.remove(edit);
            if (edits.isEmpty()) memoryEdits.remove(world);
        }
    }

    private void memoryRemoved(TrackedBlocks.ChunkId chunk, int count) {
        if (count == 0) return;
        rememberedTotal -= count;
        memorySize.merge(chunk.world(), -count, Integer::sum);
        Map<Integer, Former> m = memory.get(chunk);
        if (m != null && m.isEmpty()) memory.remove(chunk);
    }
}
