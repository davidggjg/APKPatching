package io.github.davidggjg.patchwork.hook;

import android.content.res.Resources;

/**
 * Finds resources by name in an app that got another package name. Its resources are still filed under
 * the old one, which code that asks with {@code getPackageName()} does not know.
 */
public final class ResourceNames {
    private ResourceNames() {
    }

    /** What calls to {@link Resources#getIdentifier} of the app are led to. */
    public static int getIdentifier(Resources resources, String name, String type, String packageName) {
        int id = resources.getIdentifier(name, type, packageName);
        if (id != 0 || name == null) return id;
        int colon = name.indexOf(':');
        String old = original(colon > 0 ? name.substring(0, colon) : packageName);
        if (old == null) return 0;
        return resources.getIdentifier(colon > 0 ? old + name.substring(colon) : name, type, old);
    }

    /** "patchwork.app" and "patchwork2.app" were "app" once. */
    static String original(String packageName) {
        if (packageName == null || !packageName.startsWith("patchwork")) return null;
        int dot = packageName.indexOf('.');
        for (int i = "patchwork".length(); i < dot; i++) if (!Character.isDigit(packageName.charAt(i))) return null;
        return dot < 0 ? null : packageName.substring(dot + 1);
    }
}
