package io.github.davidggjg.patchwork.hook;

import android.graphics.Color;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * One popup as the manager wrote it. The keys are shared with {@code DialogModels.kt} of the engine
 * module, and every one of them is optional so an old app keeps reading a newer file.
 */
public final class DialogSpec {
    public static final String TYPE_DIALOG = "dialog";
    public static final String TYPE_SHEET = "sheet";
    public static final String TYPE_BANNER = "banner";
    public static final String TYPE_TOAST = "toast";

    public static final class Button {
        public final String text;
        public final String action;
        public final String value;

        Button(JSONObject json) {
            text = json.optString("text", "OK");
            action = json.optString("action", "dismiss");
            value = json.optString("value", "");
        }
    }

    public final String id;
    /** A fingerprint of the popup as written. Empty in apps patched before it existed. */
    public final String revision;
    public final String type;
    public final String title;
    public final String message;
    /** Path of an image inside the assets, or empty. */
    public final String image;
    public final boolean imageIsCover;
    /** auto, light or dark. */
    public final String theme;
    public final int accent;
    public final List<Button> buttons = new ArrayList<Button>();
    public final boolean cancelable;
    /** Seconds the reader has to wait before the popup can be closed. */
    public final int countdown;
    public final boolean neverAgainOption;
    public final String neverAgainText;
    /** How long a banner stays, in seconds. */
    public final int duration;

    /** The page that is the popup, or empty for one that is drawn from what is above. */
    public final String html;

    public final String frequency;
    public final int everyN;
    public final int maxShows;
    public final int minLaunches;
    public final long delayMs;
    public final long startAt;
    public final long endAt;
    public final int fromHour;
    public final int toHour;
    /** Days of the week as in java.util.Calendar, Sunday being 1. Empty means every day. */
    public final List<Integer> days = new ArrayList<Integer>();

    /** What this device remembers the popup by. An edited popup is a new one, and is due again. */
    public String historyKey() {
        return revision.isEmpty() ? id : id + "@" + revision;
    }

    public DialogSpec(JSONObject json) {
        id = json.optString("id", "dialog");
        revision = json.optString("revision", "");
        type = json.optString("type", TYPE_DIALOG);
        title = json.optString("title", "");
        message = json.optString("message", "");
        image = json.optString("image", "");
        imageIsCover = "cover".equals(json.optString("imageStyle", "icon"));
        theme = json.optString("theme", "auto");
        accent = parseColor(json.optString("accent", ""), 0xFF2B4373);
        cancelable = json.optBoolean("cancelable", true);
        countdown = Math.max(0, json.optInt("countdown", 0));
        neverAgainOption = json.optBoolean("neverAgain", false);
        neverAgainText = json.optString("neverAgainText", "Don't show again");
        duration = Math.max(2, json.optInt("duration", 6));

        html = json.optBoolean("byCode", false) ? json.optString("html", "") : "";

        JSONArray list = json.optJSONArray("buttons");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject button = list.optJSONObject(i);
            if (button != null) buttons.add(new Button(button));
        }

        JSONObject rules = json.optJSONObject("rules");
        if (rules == null) rules = new JSONObject();
        frequency = rules.optString("frequency", "always");
        everyN = Math.max(1, rules.optInt("everyN", 1));
        maxShows = rules.optInt("maxShows", 0);
        minLaunches = rules.optInt("minLaunches", 0);
        delayMs = Math.max(0, rules.optLong("delayMs", 0));
        startAt = rules.optLong("startAt", 0);
        endAt = rules.optLong("endAt", 0);
        fromHour = rules.optInt("fromHour", 0);
        toHour = rules.optInt("toHour", 24);
        JSONArray week = rules.optJSONArray("days");
        for (int i = 0; week != null && i < week.length(); i++) days.add(week.optInt(i));
    }

    public static List<DialogSpec> parse(String text) throws JSONException {
        List<DialogSpec> specs = new ArrayList<DialogSpec>();
        JSONArray list = new JSONObject(text).optJSONArray("dialogs");
        for (int i = 0; list != null && i < list.length(); i++) {
            JSONObject item = list.optJSONObject(i);
            if (item != null) specs.add(new DialogSpec(item));
        }
        return specs;
    }

    private static int parseColor(String text, int fallback) {
        try {
            return text.isEmpty() ? fallback : Color.parseColor(text) | 0xFF000000;
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }
}
