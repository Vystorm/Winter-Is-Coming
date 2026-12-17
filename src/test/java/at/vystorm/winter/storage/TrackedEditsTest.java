package at.vystorm.winter.storage;

import static org.junit.jupiter.api.Assertions.*;

import at.vystorm.winter.storage.TrackedBlocksTest.MapStorage;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Bulk edits on the chunk records ({@link TrackedEdits}) seen through the store. */
class TrackedEditsTest {
    /** One edit that wrote the given cells of chunk 0/0 to one state. */
    private static TrackedBlocks.EditedCells cells(boolean undo, String state, int[]... xyz) {
        return new TrackedBlocks.EditedCells() {
            public UUID world() { return TrackedBlocksTest.WORLD; }
            public int chunkX() { return 0; }
            public int chunkZ() { return 0; }
            public boolean undo() { return undo; }
            public UUID edit() { return new UUID(0, 7); }
            public int size() { return xyz.length; }
            public int x(int i) { return xyz[i][0]; }
            public int y(int i) { return xyz[i][1]; }
            public int z(int i) { return xyz[i][2]; }
            public int afterId(int i) { return 1; }
            public String text(int stateId) { return state; }
        };
    }

    @Test
    void givenAChunkThatIsNotLoaded_whenAnEditArrives_thenNothingChanges() {
        TrackedBlocks blocks = TrackedBlocksTest.store(new MapStorage());

        var outcome = blocks.edited(cells(false, "minecraft:stone", new int[]{1, 64, 1}));

        assertEquals(TrackedBlocks.EditOutcome.NONE, outcome);
        assertEquals(0, blocks.remembered());
    }

    @Test
    void givenATrackedPosition_whenAnEditWritesItsOriginalBack_thenThePositionIsForgotten() {
        TrackedBlocks blocks = TrackedBlocksTest.store(new MapStorage());
        blocks.load(TrackedBlocksTest.chunk(0, 0), (x, y, z) -> "minecraft:air");
        var key = TrackedBlocksTest.key(1, 64, 1);
        assertNotNull(blocks.intent(key, "minecraft:air", TrackedBlocksTest.snow(1)));

        var outcome = blocks.edited(cells(false, "minecraft:air", new int[]{1, 64, 1}));

        assertEquals(1, outcome.forgotten());
        assertNull(blocks.get(key));
    }
}
