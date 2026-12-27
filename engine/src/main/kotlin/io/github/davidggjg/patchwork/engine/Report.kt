package io.github.davidggjg.patchwork.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** What there was to learn about an app by reading all of it, and the patches that came out of that. */
@Serializable
data class AppReport(
    /** [CURRENT] when it was made. Another one looks for other things, so the app is read again. */
    val format: Int = CURRENT,
    val packageName: String,
    val versionCode: Long,
    val classes: Int = 0,
    val methods: Int = 0,
    val screens: Int = 0,
    /** What the app is built with when that is not Android's own way. Code in there is out of reach. */
    val builtWith: List<String> = emptyList(),
    /** Ad networks and trackers that were seen but are too well hidden to turn off. */
    val beyondReach: List<String> = emptyList(),
    val patches: List<MadePatch> = emptyList()
) {
    companion object {
        const val CURRENT = 1
    }
}

/** A patch made for one app from what was found in it. The app puts it in words, by its kind and target. */
@Serializable
data class MadePatch(
    val kind: MadeKind,
    /** What exactly, in the terms of the kind. */
    val target: String = "",
    /** What to call the target, where it has a name of its own. */
    val title: String = "",
    /** For a switch, what it becomes. */
    val turnOn: Boolean = false,
    /** In how many places of the app it was found. */
    val places: Int = 0,
    /** The names of a few of them. */
    val examples: List<String> = emptyList()
) {
    val key get() = if (target.isEmpty()) kind.id else "${kind.id}:$target"

    /** What nearly everyone wants, and what the rest of the app does not notice. */
    val recommended
        get() = when (kind) {
            MadeKind.ADS, MadeKind.TRACKER -> true
            MadeKind.PERMISSION -> target == PermissionGroup.AD_ID.name
            MadeKind.NAG -> target == Nag.ADS.name || target == Nag.RATE.name || target == Nag.PROMO.name
            else -> false
        }

    companion object {
        /** What can be told of a patch by its [key] alone, for a history that outlives reports. Null when it is none. */
        fun of(key: String): MadePatch? {
            val kind = MadeKind.entries.firstOrNull { it.id == key.substringBefore(':') } ?: return null
            val target = key.substringAfter(':', "")
            val title = if (kind == MadeKind.SWITCH) SwitchId.of(target).title else target
            return MadePatch(kind, target, title)
        }
    }
}

@Serializable
enum class MadeKind(val id: String) {
    /** An ad network, by the name in [Sdks]. */
    @SerialName("ads") ADS("ads"),
    /** A service that is told what the user does, by the name in [Sdks]. */
    @SerialName("tracker") TRACKER("tracker"),
    /** Something the app's own code shows unasked, a [Nag]. */
    @SerialName("nag") NAG("nag"),
    /** A [PermissionGroup]. */
    @SerialName("permission") PERMISSION("permission"),
    @SerialName("screenshots") SCREENSHOTS("screenshots"),
    @SerialName("rotation") ROTATION("rotation"),
    @SerialName("split-screen") SPLIT_SCREEN("split-screen"),
    @SerialName("boot") BOOT("boot"),
    /** A yes or no in the code, the settings, or on the server of the app. A [SwitchId]. */
    @SerialName("switch") SWITCH("switch")
}

enum class Nag { ADS, RATE, PROMO, SURVEY, UPDATE, NEWS }

/** Permissions the user can also say no to while the app runs, so apps are used to being without. */
enum class PermissionGroup(vararg names: String) {
    AD_ID(
        "com.google.android.gms.permission.AD_ID", "android.permission.ACCESS_ADSERVICES_AD_ID",
        "android.permission.ACCESS_ADSERVICES_ATTRIBUTION", "android.permission.ACCESS_ADSERVICES_TOPICS",
        "android.permission.ACCESS_ADSERVICES_CUSTOM_AUDIENCE"
    ),
    LOCATION(
        "android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION",
        "android.permission.ACCESS_BACKGROUND_LOCATION"
    ),
    CONTACTS("android.permission.READ_CONTACTS", "android.permission.WRITE_CONTACTS", "android.permission.GET_ACCOUNTS"),
    CAMERA("android.permission.CAMERA"),
    MICROPHONE("android.permission.RECORD_AUDIO"),
    CALENDAR("android.permission.READ_CALENDAR", "android.permission.WRITE_CALENDAR"),
    SMS(
        "android.permission.READ_SMS", "android.permission.SEND_SMS", "android.permission.RECEIVE_SMS",
        "android.permission.RECEIVE_MMS", "android.permission.RECEIVE_WAP_PUSH"
    ),
    CALLS("android.permission.READ_CALL_LOG", "android.permission.WRITE_CALL_LOG", "android.permission.PROCESS_OUTGOING_CALLS"),
    PHONE("android.permission.READ_PHONE_STATE", "android.permission.READ_PHONE_NUMBERS"),
    ACTIVITY("android.permission.ACTIVITY_RECOGNITION"),
    NOTIFICATIONS("android.permission.POST_NOTIFICATIONS");

    val names = names.toSet()
}

/** Where the answer to a yes or no question of the app comes from, and its name there. */
internal data class SwitchId(val origin: Origin, val name: String) {
    enum class Origin(val id: String) { SERVER("server"), SETTING("setting"), CODE("code") }

    val title get() = wordsOf(name.substringAfter("->")).joinToString(" ")

    override fun toString() = "${origin.id}:$name"

    companion object {
        fun of(target: String) = SwitchId(Origin.entries.first { it.id == target.substringBefore(':') }, target.substringAfter(':'))
    }
}
