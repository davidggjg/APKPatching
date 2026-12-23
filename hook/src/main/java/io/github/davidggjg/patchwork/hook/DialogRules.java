package io.github.davidggjg.patchwork.hook;

import java.util.Calendar;

/** Decides whether a popup is due. Holds no state of its own, so it is tested without Android. */
public final class DialogRules {
    /** What this device remembers about one popup. */
    public static final class History {
        public final int shows;
        public final long lastShownAt;
        public final long lastVersion;
        public final boolean never;

        public History(int shows, long lastShownAt, long lastVersion, boolean never) {
            this.shows = shows;
            this.lastShownAt = lastShownAt;
            this.lastVersion = lastVersion;
            this.never = never;
        }
    }

    private DialogRules() {
    }

    public static boolean isDue(DialogSpec spec, History history, int launches, long appVersion, Calendar now) {
        long time = now.getTimeInMillis();
        if (history.never) return false;
        if (spec.maxShows > 0 && history.shows >= spec.maxShows) return false;
        if (launches < spec.minLaunches) return false;
        if (spec.startAt > 0 && time < spec.startAt) return false;
        if (spec.endAt > 0 && time > spec.endAt) return false;
        if (!spec.days.isEmpty() && !spec.days.contains(now.get(Calendar.DAY_OF_WEEK))) return false;
        if (!isWithinHours(spec, now.get(Calendar.HOUR_OF_DAY))) return false;

        String frequency = spec.frequency;
        if ("once".equals(frequency)) return history.shows == 0;
        if ("version".equals(frequency)) return history.shows == 0 || history.lastVersion != appVersion;
        if ("daily".equals(frequency)) return history.shows == 0 || !isSameDay(now, history.lastShownAt);
        if ("every_n".equals(frequency)) return (launches - 1) % spec.everyN == 0;
        return true;
    }

    private static boolean isWithinHours(DialogSpec spec, int hour) {
        if (spec.fromHour == spec.toHour) return true;
        // 22 to 6 runs over midnight
        return spec.fromHour < spec.toHour
                ? hour >= spec.fromHour && hour < spec.toHour
                : hour >= spec.fromHour || hour < spec.toHour;
    }

    private static boolean isSameDay(Calendar now, long then) {
        Calendar other = (Calendar) now.clone();
        other.setTimeInMillis(then);
        return now.get(Calendar.YEAR) == other.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == other.get(Calendar.DAY_OF_YEAR);
    }
}
