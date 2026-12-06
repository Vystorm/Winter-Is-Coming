package at.vystorm.winter.season;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.*;

/**
 * Season settings per world and per season spot (1.32.0). Each place may set any of the {@link Key}s; a key it does not
 * set comes from the next place out: spot, then world, then the global settings of {@code config.yml}. Pure values,
 * tested without a server.
 */
public final class SeasonRules {
    private SeasonRules() {}

    /** The value kinds of a key: switch, choice, whole number or share. */
    public enum Kind { BOOL, CHOICE, INT, DOUBLE }

    /** One setting of a place, with its config key and the values the menus step through. */
    public enum Key {
        /** false: no season at all here (no snow, no cold, no plants), whatever the rest says. */
        ACTIVE("active", Kind.BOOL, List.of(true, false)),
        /** cycle = the calendar decides; spring, summer, autumn or winter = always that season. */
        SEASON("season", Kind.CHOICE, List.of("cycle", "spring", "summer", "autumn", "winter")),
        /** How the cycle runs: real year, one season per month, one per week. */
        MODE("mode", Kind.CHOICE, List.of("real", "monthly", "weekly")),
        /** Days per season of the cycle; 0 = as the mode says. */
        LENGTH_DAYS("length-days", Kind.INT, List.of(0, 1, 2, 3, 5, 7, 14, 30, 60, 91)),
        /** Days the calendar of this place runs ahead (negative: behind). */
        OFFSET_DAYS("offset-days", Kind.INT, List.of(-182, -91, -60, -30, -14, -7, -3, -1, 0, 1, 3, 7, 14, 30, 60, 91, 182)),
        /** Plants change with spring, summer and autumn here. */
        PLANTS("plants", Kind.BOOL, List.of(true, false)),
        /** The plugin lays snow and ice here. */
        SNOW("snow", Kind.BOOL, List.of(true, false)),
        /** Share of the snow depth, 0..1. */
        SNOW_STRENGTH("snow-strength", Kind.DOUBLE, List.of(0.0, 0.25, 0.5, 0.75, 1.0)),
        /** Players get cold here. */
        COLD("cold", Kind.BOOL, List.of(true, false)),
        /** How fast players get cold here, 0..3 (1 = as everywhere). */
        COLD_STRENGTH("cold-strength", Kind.DOUBLE, List.of(0.0, 0.5, 1.0, 1.5, 2.0, 3.0));

        private final String path;
        private final Kind kind;
        private final List<Object> steps;
        Key(String path, Kind kind, List<?> steps) { this.path = path; this.kind = kind; this.steps = List.copyOf(steps); }
        public String path() { return path; }
        public Kind kind() { return kind; }
        /** The values a menu click steps through. */
        public List<Object> steps() { return steps; }

        public static Optional<Key> byPath(String text) {
            String wanted = String.valueOf(text).trim().toLowerCase(Locale.ROOT);
            for (Key key : values()) if (key.path.equals(wanted)) return Optional.of(key);
            return Optional.empty();
        }

        /** Reads a typed value; throws IllegalArgumentException for anything out of range. */
        public Object parse(String text) {
            String t = String.valueOf(text).trim().toLowerCase(Locale.ROOT);
            return switch (kind) {
                case BOOL -> switch (t) {
                    case "true", "on", "yes" -> true;
                    case "false", "off", "no" -> false;
                    default -> throw new IllegalArgumentException(text);
                };
                case CHOICE -> { if (!steps.contains(t)) throw new IllegalArgumentException(text); yield t; }
                case INT -> clampInt(Integer.parseInt(t));
                case DOUBLE -> clampDouble(Double.parseDouble(t));
            };
        }

        /** A value as stored in YAML (any type), checked and clamped; null when unusable. */
        public Object coerce(Object raw) {
            if (raw == null) return null;
            try {
                return switch (kind) {
                    case BOOL -> raw instanceof Boolean b ? b : parse(raw.toString());
                    case CHOICE -> parse(raw.toString());
                    case INT -> raw instanceof Number n ? clampInt(n.intValue()) : parse(raw.toString());
                    case DOUBLE -> raw instanceof Number n ? clampDouble(n.doubleValue()) : parse(raw.toString());
                };
            } catch (RuntimeException unusable) {
                return null;
            }
        }

        private int clampInt(int value) {
            return this == LENGTH_DAYS ? Math.clamp(value, 0, 365) : Math.clamp(value, -365, 365);
        }
        private double clampDouble(double value) {
            if (!Double.isFinite(value)) throw new IllegalArgumentException("not a number");
            return this == SNOW_STRENGTH ? Math.clamp(value, 0, 1) : Math.clamp(value, 0, 3);
        }

        /**
         * The next value a menu click sets: {@code null} (inherit) first, then the steps; {@code +1} forward, {@code -1}
         * back, wrapping. A value between two steps goes to the next step in that direction.
         */
        public Object step(Object current, int direction) {
            List<Object> ring = new ArrayList<>();
            ring.add(null);
            ring.addAll(steps);
            int at = ring.indexOf(current);
            if (at < 0) {
                // between steps: find the nearest step position for numbers
                double value = current instanceof Number n ? n.doubleValue() : 0;
                at = 1;
                for (int i = 1; i < ring.size(); i++) if (((Number) ring.get(i)).doubleValue() <= value) at = i;
                if (direction < 0) return ring.get(at);
            }
            return ring.get(Math.floorMod(at + direction, ring.size()));
        }
    }

    /** The settings one place sets itself; missing keys are inherited. Immutable. */
    public record Rule(Map<Key, Object> values) {
        public static final Rule EMPTY = new Rule(Map.of());
        public Rule {
            EnumMap<Key, Object> copy = new EnumMap<>(Key.class);
            values.forEach((k, v) -> { if (k != null && v != null) copy.put(k, v); });
            values = Collections.unmodifiableMap(copy);
        }
        public Object get(Key key) { return values.get(key); }
        public boolean isEmpty() { return values.isEmpty(); }
        public Rule with(Key key, Object value) {
            EnumMap<Key, Object> next = new EnumMap<>(Key.class);
            next.putAll(values);
            if (value == null) next.remove(key); else next.put(key, key.coerce(value));
            return new Rule(next);
        }
        /** From YAML values by config key ({@code season: winter}); unknown keys and bad values are left out. */
        public static Rule read(Map<String, ?> raw) {
            if (raw == null || raw.isEmpty()) return EMPTY;
            EnumMap<Key, Object> values = new EnumMap<>(Key.class);
            for (Key key : Key.values()) {
                Object value = key.coerce(raw.get(key.path));
                if (value != null) values.put(key, value);
            }
            return new Rule(values);
        }
        /** By config key, in key order, for saving. */
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            values.forEach((k, v) -> out.put(k.path(), v));
            return out;
        }
    }

    /** Every key with a value: a place's own settings over its world's over the global ones. */
    public record Resolved(boolean active, String season, SeasonClock.Mode mode, int lengthDays, int offsetDays, boolean plants,
                           boolean snow, double snowStrength, boolean cold, double coldStrength) {}

    /**
     * The global settings as a full rule: what every place inherits when it sets nothing.
     * @param seasonsOn {@code seasons.enabled}: the year-round plants and the monthly/weekly cycle
     */
    public static Rule global(boolean seasonsOn, SeasonClock.Mode mode) {
        return new Rule(Map.of(Key.ACTIVE, true, Key.SEASON, "cycle", Key.MODE, (seasonsOn ? mode : SeasonClock.Mode.REAL).name().toLowerCase(Locale.ROOT),
                Key.LENGTH_DAYS, 0, Key.OFFSET_DAYS, 0, Key.PLANTS, seasonsOn, Key.SNOW, true, Key.SNOW_STRENGTH, 1.0,
                Key.COLD, true, Key.COLD_STRENGTH, 1.0));
    }

    /** Innermost first: {@code resolve(spot, world, global)}; null rules are skipped. The last rule must set every key. */
    public static Resolved resolve(Rule... chain) {
        Map<Key, Object> out = new EnumMap<>(Key.class);
        for (int i = chain.length - 1; i >= 0; i--) if (chain[i] != null) out.putAll(chain[i].values());
        for (Key key : Key.values()) if (!out.containsKey(key)) throw new IllegalArgumentException("missing " + key.path());
        return new Resolved((Boolean) out.get(Key.ACTIVE), (String) out.get(Key.SEASON), SeasonClock.Mode.parse((String) out.get(Key.MODE)),
                ((Number) out.get(Key.LENGTH_DAYS)).intValue(), ((Number) out.get(Key.OFFSET_DAYS)).intValue(), (Boolean) out.get(Key.PLANTS),
                (Boolean) out.get(Key.SNOW), ((Number) out.get(Key.SNOW_STRENGTH)).doubleValue(), (Boolean) out.get(Key.COLD),
                ((Number) out.get(Key.COLD_STRENGTH)).doubleValue());
    }

    /**
     * The season at one place on one day.
     * @param intensity winter strength 0..1 (cold, storms, weather)
     * @param snowIntensity what the snow depth follows: {@code intensity * snow-strength}, 0 with snow off
     */
    public record Local(SeasonClock.Season season, double progress, double intensity, String phase, boolean plants, double snowIntensity,
                        boolean cold, double coldStrength) {
        public static final Local NONE = new Local(SeasonClock.Season.SUMMER, 0, 0, "OFF", false, 0, false, 0);
        public boolean winter() { return intensity > 0; }
        /** Full winter for good: a permanent blizzard zone. */
        public static final Local BLIZZARD = new Local(SeasonClock.Season.WINTER, 0.5, 1, "WINTER", false, 1, true, 1);
    }

    /**
     * The season on {@code date} for resolved settings: the same rules the global season always used (real calendar, or a
     * monthly/weekly cycle whose winter runs through the winter calendar), plus a fixed season, an own length and an offset.
     */
    public static Local compute(Resolved r, LocalDate date, SeasonCalendar calendar, LocalDate anchor) {
        if (!r.active()) return Local.NONE;
        LocalDate day = date.plusDays(r.offsetDays());
        SeasonClock.Season season;
        double progress, intensity;
        String phase;
        if (!r.season().equals("cycle")) {
            season = SeasonClock.Season.valueOf(r.season().toUpperCase(Locale.ROOT));
            progress = 0.5;
            boolean winter = season == SeasonClock.Season.WINTER;
            intensity = winter ? 1 : 0;
            phase = winter ? "WINTER" : "OFF";
        } else if (r.lengthDays() > 0) {
            long days = ChronoUnit.DAYS.between(anchor, day);
            season = SeasonClock.Season.values()[(int) Math.floorMod(Math.floorDiv(days, (long) r.lengthDays()), 4L)];
            progress = Math.floorMod(days, (long) r.lengthDays()) / (double) r.lengthDays();
            var run = season == SeasonClock.Season.WINTER ? calendar.at(calendar.winterDate(progress)) : null;
            intensity = run == null ? 0 : run.intensity();
            phase = run == null ? "OFF" : run.phase();
        } else if (r.mode() == SeasonClock.Mode.REAL) {
            var state = calendar.at(day);
            intensity = state.intensity();
            phase = state.phase();
            var now = new SeasonClock(true, SeasonClock.Mode.REAL, anchor).at(day, intensity > 0);
            season = now.season();
            progress = now.progress();
        } else {
            var now = new SeasonClock(true, r.mode(), anchor).at(day, false);
            season = now.season();
            progress = now.progress();
            var run = season == SeasonClock.Season.WINTER ? calendar.at(calendar.winterDate(progress)) : null;
            intensity = run == null ? 0 : run.intensity();
            phase = run == null ? "OFF" : run.phase();
        }
        double snow = r.snow() ? intensity * r.snowStrength() : 0;
        return new Local(season, progress, intensity, phase, r.plants(), snow, r.cold(), r.coldStrength());
    }
}
