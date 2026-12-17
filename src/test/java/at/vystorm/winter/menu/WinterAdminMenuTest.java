package at.vystorm.winter.menu;

import at.vystorm.winter.*;


import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class WinterAdminMenuTest {
    @Test void changingSpeedPreservesAnOwnersPeriodAndColumnBudget() {
        var plugin = org.mockito.Mockito.mock(WinterPlugin.class);
        var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        config.set("performance.period-ticks",9);
        config.set("performance.columns-per-cycle",230);
        org.mockito.Mockito.when(plugin.getConfig()).thenReturn(config);
        org.mockito.Mockito.when(plugin.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(player.isOnline()).thenReturn(true);
        org.mockito.Mockito.when(player.hasPermission("winter.admin")).thenReturn(true);
        org.mockito.Mockito.when(plugin.lang()).thenReturn(org.mockito.Mockito.mock(Vystorm.vystorm_core.lang.Lang.class));
        try (var server = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            new WinterAdminMenu(plugin,null).applySpeed(player,80);
        }
        assertEquals(9,config.getInt("performance.period-ticks"));
        assertEquals(230,config.getInt("performance.columns-per-cycle"));
        assertEquals(80,config.getInt("performance.changes-per-cycle"));
    }
    @Test void hubSnowfallSliderPreservesTheSavedSwitchAndRejectsZero() {
        var plugin = org.mockito.Mockito.mock(WinterPlugin.class);
        var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
        var config = new org.bukkit.configuration.file.YamlConfiguration();
        var lang = org.mockito.Mockito.mock(Vystorm.vystorm_core.lang.Lang.class);
        org.mockito.Mockito.when(plugin.lang()).thenReturn(lang);
        org.mockito.Mockito.when(plugin.getConfig()).thenReturn(config);
        org.mockito.Mockito.when(plugin.isEnabled()).thenReturn(true);
        org.mockito.Mockito.when(plugin.on(WinterSwitches.Feature.HUB_MODE)).thenReturn(true);
        org.mockito.Mockito.when(player.isOnline()).thenReturn(true);
        org.mockito.Mockito.when(player.hasPermission("winter.admin")).thenReturn(true);
        config.set("snowfall.enabled", false);
        var menu = new WinterAdminMenu(plugin, null);
        try (var server = org.mockito.Mockito.mockStatic(org.bukkit.Bukkit.class)) {
            menu.applySnowfall(player, 100);
            menu.applySnowfall(player, 0);
        }
        assertFalse(config.getBoolean("snowfall.enabled"));
        assertEquals(100, config.getInt("snowfall.amount"));
        org.mockito.Mockito.verify(plugin).saveConfig();
        org.mockito.Mockito.verify(lang).send(player, "hub-snowfall-required");
    }

    @Test void speedStaysInRangeAndColumnsFollow() {
        assertArrayEquals(new int[]{4, 24}, WinterAdminMenu.speedSettings(1));
        assertArrayEquals(new int[]{16, 96}, WinterAdminMenu.speedSettings(16));
        assertArrayEquals(new int[]{512, 3072}, WinterAdminMenu.speedSettings(9999));
        assertArrayEquals(new int[]{100, 600}, WinterAdminMenu.speedSettings(99.6f));
    }
}
