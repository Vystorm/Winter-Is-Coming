package at.vystorm.winter;

import at.vystorm.winter.menu.*;

import Vystorm.vystorm_core.API;
import Vystorm.vystorm_core.CoreApi;
import Vystorm.vystorm_core.schedule.TaskGroup;
import at.vystorm.winter.season.AdventCalendar;
import at.vystorm.winter.season.SeasonCalendar;
import at.vystorm.winter.world.Snowfall;
import at.vystorm.winter.world.WinterListeners;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.MonthDay;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.Listener;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class HubModeStartupTest {
    @TempDir Path folder;

    @Test void plainHubRegistersOnlySnowAndHolidayServices() {
        checkStartup(false);
    }

    @Test void keepingSnowballAddsItsListenerDamageStageAndSaveTimer() {
        checkStartup(true);
    }

    private void checkStartup(boolean snowball) {
        var config = YamlConfiguration.loadConfiguration(new InputStreamReader(
                getClass().getResourceAsStream("/config.yml"), StandardCharsets.UTF_8));
        config.set("hub-mode.enabled", true);
        if (snowball) config.set("hub-mode.keep", List.of("snowball-fight"));

        var owner = mock(WinterBootstrap.class);
        var plugin = new WinterPlugin(owner);
        var server = mock(Server.class, RETURNS_DEEP_STUBS);
        var core = mock(API.class, RETURNS_DEEP_STUBS);
        var tasks = mock(TaskGroup.class);
        when(core.tasks().of(owner, "WinterIsComing")).thenReturn(tasks);
        doReturn(config).when(owner).getConfig();
        doReturn(server).when(owner).getServer();
        doReturn(folder.toFile()).when(owner).getDataFolder();
        doReturn("Winter").when(owner).getName();
        doReturn("Winter").when(owner).toString();
        when(owner.namespace()).thenReturn("winter");
        when(core.lang().register(owner).ref(anyString())).thenAnswer(call -> call.getArgument(0));
        doReturn(Logger.getAnonymousLogger()).when(owner).getLogger();
        var settings = mock(WinterSettings.class);
        when(settings.zone()).thenReturn(ZoneOffset.UTC);
        when(settings.christmasStart()).thenReturn(MonthDay.of(12, 24));
        when(settings.christmasEnd()).thenReturn(MonthDay.of(12, 26));
        var season = new SeasonCalendar(MonthDay.of(11, 1), MonthDay.of(12, 1), MonthDay.of(2, 1), MonthDay.of(3, 1));
        when(settings.calendar()).thenReturn(season);
        try (var api = mockStatic(CoreApi.class); var bukkit = mockStatic(Bukkit.class);
             var parsed = mockStatic(WinterSettings.class); var doors = mockStatic(AdventCalendar.Settings.class)) {
            api.when(() -> CoreApi.atLeast("0.88.0")).thenReturn(true);
            api.when(CoreApi::api).thenReturn(Optional.of(core));
            parsed.when(() -> WinterSettings.read(any())).thenReturn(settings);
            doors.when(() -> AdventCalendar.Settings.read(any())).thenReturn(mock(AdventCalendar.Settings.class));
            plugin.onEnable();
            verify(server.getPluginManager(), never()).disablePlugin(owner);
            var listeners = ArgumentCaptor.forClass(Listener.class);
            verify(server.getPluginManager(), times(snowball ? 5 : 4)).registerEvents(listeners.capture(), eq(owner));
            var installed = listeners.getAllValues();
            assertTrue(installed.stream().anyMatch(CalendarMenu.class::isInstance));
            assertTrue(installed.stream().anyMatch(WinterListeners.class::isInstance));
            assertEquals(snowball, installed.stream().anyMatch(SnowballFight.class::isInstance));
            verify(tasks).timer(eq(1L), eq(1L), any());
            verify(tasks).timer(eq(1L), eq(20L), any());
            verify(tasks).timer(eq(9L), eq((long) Snowfall.PERIOD_TICKS), any());
            verify(tasks, times(snowball ? 1 : 0)).timer(eq(600L), eq(600L), any());
            verify(tasks, never()).timer(eq(5L), anyLong(), any());
            verify(tasks, never()).timer(eq(3L), anyLong(), any());
            verify(tasks, never()).timer(eq(7L), anyLong(), any());
            verifyNoMoreInteractions(tasks);
            verify(core.priority().stages(), times(snowball ? 1 : 0)).handle(eq(owner),
                    eq(org.bukkit.event.entity.EntityDamageByEntityEvent.class),
                    eq(Vystorm.vystorm_core._coreMethods.eventRegulator.EventStage.OBSERVE), any());
            verify(core, never()).events();
            verify(core, never()).registerTutorial(owner);
        }
    }
}
