package at.vystorm.winter.season;

import static org.junit.jupiter.api.Assertions.*;

import at.vystorm.winter.season.SeasonClock.Mode;
import at.vystorm.winter.season.SeasonClock.Season;
import at.vystorm.winter.season.SeasonRules.Key;
import at.vystorm.winter.season.SeasonRules.Rule;
import java.time.LocalDate;
import java.time.MonthDay;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SeasonRulesTest {
    static final SeasonCalendar CAL = new SeasonCalendar(MonthDay.of(11, 15), MonthDay.of(12, 24), MonthDay.of(2, 1), MonthDay.of(3, 1));
    static final LocalDate ANCHOR = SeasonClock.DEFAULT_ANCHOR;

    @Test void givenNothingSet_whenResolved_thenEveryKeyComesFromTheGlobalSettings() {
        var r = SeasonRules.resolve(Rule.EMPTY, Rule.EMPTY, SeasonRules.global(true, Mode.WEEKLY));
        assertTrue(r.active());
        assertEquals("cycle", r.season());
        assertEquals(Mode.WEEKLY, r.mode());
        assertTrue(r.plants());
        assertTrue(r.snow());
        assertEquals(1.0, r.snowStrength());
        assertTrue(r.cold());
        // seasons.enabled off: no plants and always the real year, whatever seasons.mode says (as before 1.32.0)
        var off = SeasonRules.resolve(SeasonRules.global(false, Mode.WEEKLY));
        assertEquals(Mode.REAL, off.mode());
        assertFalse(off.plants());
    }

    @Test void givenSpotWorldAndGlobal_whenResolved_thenTheInnermostPlaceWinsKeyByKey() {
        Rule world = Rule.read(Map.of("season", "summer", "cold", false, "snow-strength", 0.5));
        Rule spot = Rule.read(Map.of("season", "winter"));
        var inSpot = SeasonRules.resolve(spot, world, SeasonRules.global(false, Mode.REAL));
        assertEquals("winter", inSpot.season(), "the spot's own value");
        assertFalse(inSpot.cold(), "not set by the spot: the world's");
        assertEquals(0.5, inSpot.snowStrength(), "not set by the spot: the world's");
        assertTrue(inSpot.snow(), "set by nobody: global");
        var inWorld = SeasonRules.resolve(world, SeasonRules.global(false, Mode.REAL));
        assertEquals("summer", inWorld.season());
    }

    @Test void givenTheGlobalRule_whenComputed_thenItMatchesTheSeasonTheWholePluginAlwaysUsed() {
        // The calculation of WinterPlugin.refresh(): real calendar, or the cycle's winter mapped onto the winter calendar.
        for (Mode mode : Mode.values()) for (boolean seasonsOn : new boolean[]{false, true})
            for (LocalDate day = LocalDate.of(2026, 1, 1); day.isBefore(LocalDate.of(2027, 1, 1)); day = day.plusDays(3)) {
                var clock = new SeasonClock(seasonsOn, mode, ANCHOR);
                double expected;
                String phase;
                if (clock.enabled() && clock.mode() != Mode.REAL) {
                    var now = clock.at(day, false);
                    var run = now.season() == Season.WINTER ? CAL.at(CAL.winterDate(now.progress())) : new SeasonCalendar.State(0, "OFF", 0, null, 0);
                    expected = run.intensity();
                    phase = run.phase();
                } else {
                    expected = CAL.at(day).intensity();
                    phase = CAL.at(day).phase();
                }
                var local = SeasonRules.compute(SeasonRules.resolve(SeasonRules.global(seasonsOn, mode)), day, CAL, ANCHOR);
                assertEquals(expected, local.intensity(), 1e-9, mode + " " + seasonsOn + " " + day);
                assertEquals(phase, local.phase(), mode + " " + seasonsOn + " " + day);
                assertEquals(expected, local.snowIntensity(), 1e-9);
                if (seasonsOn) assertEquals(clock.at(day, expected > 0).season(), local.season(), mode + " " + day);
            }
    }

    @Test void givenAFixedSeason_whenComputed_thenItStaysWhateverTheDate() {
        var summer = SeasonRules.resolve(Rule.read(Map.of("season", "summer")), SeasonRules.global(true, Mode.REAL));
        var winter = SeasonRules.resolve(Rule.read(Map.of("season", "winter")), SeasonRules.global(true, Mode.REAL));
        for (LocalDate day : new LocalDate[]{LocalDate.of(2026, 1, 10), LocalDate.of(2026, 7, 10), LocalDate.of(2026, 12, 24)}) {
            var s = SeasonRules.compute(summer, day, CAL, ANCHOR);
            assertEquals(Season.SUMMER, s.season());
            assertEquals(0, s.intensity());
            assertTrue(s.plants());
            var w = SeasonRules.compute(winter, day, CAL, ANCHOR);
            assertEquals(Season.WINTER, w.season());
            assertEquals(1, w.intensity());
            assertEquals("WINTER", w.phase());
        }
    }

    @Test void givenAnOffsetOrAnOwnLength_whenComputed_thenThePlaceRunsOnItsOwnCalendar() {
        var global = SeasonRules.global(false, Mode.REAL);
        LocalDate july = LocalDate.of(2026, 7, 1);
        assertEquals(0, SeasonRules.compute(SeasonRules.resolve(global), july, CAL, ANCHOR).intensity());
        // half a year ahead: the peak of winter in July
        var ahead = SeasonRules.compute(SeasonRules.resolve(Rule.read(Map.of("offset-days", 176)), global), july, CAL, ANCHOR);
        assertEquals(1, ahead.intensity(), 1e-9, "Dec 24 is the peak");
        // 2 days per season: spring, spring, summer, summer, autumn, autumn, winter, winter, spring ...
        var fast = SeasonRules.resolve(Rule.read(Map.of("length-days", 2)), global);
        assertEquals(Season.SPRING, SeasonRules.compute(fast, ANCHOR, CAL, ANCHOR).season());
        assertEquals(Season.SUMMER, SeasonRules.compute(fast, ANCHOR.plusDays(2), CAL, ANCHOR).season());
        assertEquals(Season.WINTER, SeasonRules.compute(fast, ANCHOR.plusDays(7), CAL, ANCHOR).season());
        assertTrue(SeasonRules.compute(fast, ANCHOR.plusDays(7), CAL, ANCHOR).intensity() > 0);
        assertEquals(Season.SPRING, SeasonRules.compute(fast, ANCHOR.plusDays(8), CAL, ANCHOR).season());
    }

    @Test void givenSnowAndColdSettings_whenComputed_thenOnlyTheirOwnPartChanges() {
        LocalDate peak = LocalDate.of(2026, 12, 24);
        var global = SeasonRules.global(false, Mode.REAL);
        var half = SeasonRules.compute(SeasonRules.resolve(Rule.read(Map.of("snow-strength", 0.5, "cold-strength", 2)), global), peak, CAL, ANCHOR);
        assertEquals(1, half.intensity(), 1e-9, "still full winter for cold and storms");
        assertEquals(0.5, half.snowIntensity(), 1e-9, "half the snow depth");
        assertEquals(2, half.coldStrength());
        var noSnow = SeasonRules.compute(SeasonRules.resolve(Rule.read(Map.of("snow", false)), global), peak, CAL, ANCHOR);
        assertEquals(0, noSnow.snowIntensity());
        assertTrue(noSnow.winter());
        var inactive = SeasonRules.compute(SeasonRules.resolve(Rule.read(Map.of("active", false)), global), peak, CAL, ANCHOR);
        assertFalse(inactive.winter());
        assertFalse(inactive.cold());
        assertFalse(inactive.plants());
    }

    @Test void givenTextOrYaml_whenRead_thenValuesAreCheckedAndClamped() {
        assertEquals(true, Key.SNOW.parse("on"));
        assertEquals("winter", Key.SEASON.parse("WINTER"));
        assertEquals(365, Key.LENGTH_DAYS.parse("9999"));
        assertEquals(1.0, Key.SNOW_STRENGTH.parse("3"));
        assertThrows(IllegalArgumentException.class, () -> Key.SEASON.parse("monsoon"));
        assertThrows(IllegalArgumentException.class, () -> Key.COLD.parse("maybe"));
        Rule rule = Rule.read(Map.of("season", "monsoon", "snow", "yes", "unknown", 1, "offset-days", 12));
        assertNull(rule.get(Key.SEASON), "a bad value is left out, so the place inherits");
        assertEquals(true, rule.get(Key.SNOW));
        assertEquals(12, rule.get(Key.OFFSET_DAYS));
        assertEquals(Map.of("offset-days", 12, "snow", true), rule.toMap());
        assertTrue(rule.with(Key.SNOW, null).with(Key.OFFSET_DAYS, null).isEmpty());
    }

    @Test void givenAMenuClick_whenStepped_thenInheritComesFirstAndTheValuesWrap() {
        assertEquals(true, Key.SNOW.step(null, 1));
        assertEquals(false, Key.SNOW.step(true, 1));
        assertNull(Key.SNOW.step(false, 1), "after the last value: inherit again");
        assertEquals(false, Key.SNOW.step(null, -1));
        assertEquals("cycle", Key.SEASON.step(null, 1));
        assertEquals(7, Key.OFFSET_DAYS.step(5, 1), "between two steps: the next one up");
        assertEquals(3, Key.OFFSET_DAYS.step(5, -1), "between two steps: the next one down");
    }
}
