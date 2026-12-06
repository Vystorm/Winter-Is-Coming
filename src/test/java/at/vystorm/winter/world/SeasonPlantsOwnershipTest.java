package at.vystorm.winter.world;

import at.vystorm.winter.season.SeasonClock.Season;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SeasonPlantsOwnershipTest {
    @Test void autumnOnlyRemovesTwoOwnedHalvesOfPluginGrass() {
        var lower = mock(Block.class);
        var upper = mock(Block.class);
        try (var plants = mockStatic(SeasonPlants.class)) {
            plants.when(() -> SeasonPlants.removeOwned(Season.AUTUMN,lower,upper)).thenCallRealMethod();
            plants.when(() -> SeasonPlants.removeOwned(Season.SPRING,lower,upper)).thenCallRealMethod();
            for (Material flower : new Material[]{Material.SUNFLOWER,Material.LILAC,Material.ROSE_BUSH,Material.PEONY}) {
                when(lower.getType()).thenReturn(flower);
                assertFalse(SeasonPlants.removeOwned(Season.AUTUMN,lower,upper));
            }
            when(lower.getType()).thenReturn(Material.TALL_GRASS);
            when(upper.getType()).thenReturn(Material.TALL_GRASS);
            plants.when(() -> SeasonPlants.marked(lower,true)).thenReturn(true);
            assertFalse(SeasonPlants.removeOwned(Season.AUTUMN,lower,upper));
            plants.when(() -> SeasonPlants.marked(upper,true)).thenReturn(true);
            assertTrue(SeasonPlants.removeOwned(Season.AUTUMN,lower,upper));
            verify(lower).setType(Material.AIR,false);
            verify(upper).setType(Material.AIR,false);

            when(lower.getType()).thenReturn(Material.SWEET_BERRY_BUSH);
            assertFalse(SeasonPlants.removeOwned(Season.SPRING,lower,upper));
            plants.when(() -> SeasonPlants.marked(lower,false)).thenReturn(true);
            assertTrue(SeasonPlants.removeOwned(Season.SPRING,lower,upper));
        }
    }
}
