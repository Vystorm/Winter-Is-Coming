package at.vystorm.winter.storage;

import static org.junit.jupiter.api.Assertions.*;

import at.vystorm.winter.storage.TrackedBlocks.ChunkId;
import at.vystorm.winter.storage.TrackedBlocksTest.MapStorage;
import java.util.*;
import org.junit.jupiter.api.Test;

/** The byte format of one chunk record ({@link TrackedFormat}), through the store that writes and reads it. */
class TrackedFormatTest {
    private static final ChunkId CHUNK = TrackedBlocksTest.chunk(0, 0);

    private static TrackedBlocks store(MapStorage storage, List<String> warnings) {
        return new TrackedBlocks(storage, null, UUID.randomUUID(), warnings::add);
    }

    @Test
    void givenCommittedRecords_whenAnotherStoreLoadsTheChunk_thenEveryPositionComesBack() {
        MapStorage storage = new MapStorage();
        TrackedBlocks first = store(storage, new ArrayList<>());
        first.load(CHUNK, (x, y, z) -> "minecraft:air");
        for (int y = -60; y < 300; y += 37) assertNotNull(first.intent(TrackedBlocksTest.key(3, y, 9), "minecraft:air", TrackedBlocksTest.snow(1)));
        first.commit();

        TrackedBlocks second = store(storage.copy(), new ArrayList<>());
        second.load(CHUNK, (x, y, z) -> "minecraft:air");

        assertEquals(first.count(CHUNK), second.count(CHUNK));
        for (int y = -60; y < 300; y += 37) {
            var key = TrackedBlocksTest.key(3, y, 9);
            assertEquals(first.get(key), second.get(key), "position at y " + y);
        }
    }

    @Test
    void givenADamagedRecord_whenTheChunkLoads_thenTheStoredBytesAreNeverOverwritten() {
        MapStorage storage = new MapStorage();
        TrackedBlocks first = store(storage, new ArrayList<>());
        first.load(CHUNK, (x, y, z) -> "minecraft:air");
        first.intent(TrackedBlocksTest.key(1, 64, 1), "minecraft:air", TrackedBlocksTest.snow(1));
        first.commit();
        byte[] damaged = storage.data.get(CHUNK);
        damaged[damaged.length - 1] ^= 0x55;
        storage.data.put(CHUNK, damaged);
        int writes = storage.writes;

        List<String> warnings = new ArrayList<>();
        TrackedBlocks second = store(storage, warnings);
        second.load(CHUNK, (x, y, z) -> "minecraft:air");
        second.commit();

        assertEquals(writes, storage.writes, "a record that could not be read is left as it is");
        assertArrayEquals(damaged, storage.data.get(CHUNK));
    }
}
