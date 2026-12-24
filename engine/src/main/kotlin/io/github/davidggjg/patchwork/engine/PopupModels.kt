package io.github.davidggjg.patchwork.engine

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * The popups that go into an app. The JSON names are what `DialogSpec.java` of the hook module reads
 * on the other side, long after this app may be gone, so they are only ever added to.
 */
@Serializable
data class PopupPack(@SerialName("dialogs") val popups: List<Popup> = emptyList())

@Serializable
data class Popup(
    val id: String,
    val type: PopupType = PopupType.DIALOG,
    val title: String = "",
    val message: String = "",
    /** A file on this device in the library, a path in the assets once it is inside an app. */
    val image: String = "",
    val imageStyle: ImageStyle = ImageStyle.ICON,
    val theme: PopupTheme = PopupTheme.AUTO,
    val accent: String = "",
    val buttons: List<PopupButton> = emptyList(),
    val cancelable: Boolean = true,
    val countdown: Int = 0,
    val neverAgain: Boolean = false,
    val neverAgainText: String = "Don't show again",
    val duration: Int = 6,
    /** Whether [html] is the popup, rather than what is chosen above. */
    val byCode: Boolean = false,
    /** A whole web page. `CodePage.java` of the hook module says what it can call. */
    val html: String = "",
    val rules: PopupRules = PopupRules(),
    /**
     * A fingerprint of everything above, filled in as the popup goes into an app. The patched app
     * remembers what it showed by id and revision, so editing a popup and patching again shows the
     * new one, while an unchanged "once" popup still shows only once.
     */
    val revision: String = ""
)

@Serializable
enum class PopupType {
    @SerialName("dialog") DIALOG,
    @SerialName("sheet") SHEET,
    @SerialName("banner") BANNER,
    @SerialName("toast") TOAST
}

@Serializable
enum class ImageStyle { @SerialName("icon") ICON, @SerialName("cover") COVER }

@Serializable
enum class PopupTheme { @SerialName("auto") AUTO, @SerialName("light") LIGHT, @SerialName("dark") DARK }

@Serializable
data class PopupButton(
    val text: String,
    val action: ButtonAction = ButtonAction.DISMISS,
    val value: String = ""
)

@Serializable
enum class ButtonAction(val needsValue: Boolean) {
    @SerialName("dismiss") DISMISS(false),
    @SerialName("url") URL(true),
    @SerialName("copy") COPY(true),
    @SerialName("share") SHARE(true),
    @SerialName("never") NEVER(false),
    @SerialName("exit") EXIT(false)
}

@Serializable
data class PopupRules(
    val frequency: Frequency = Frequency.ALWAYS,
    val everyN: Int = 3,
    /** 0 for no limit. */
    val maxShows: Int = 0,
    val minLaunches: Int = 0,
    val delayMs: Long = 0,
    /** Milliseconds since the epoch, 0 for no limit. */
    val startAt: Long = 0,
    val endAt: Long = 0,
    /** 1 is Sunday. Empty for every day. */
    val days: List<Int> = emptyList(),
    val fromHour: Int = 0,
    val toHour: Int = 24
)

@Serializable
enum class Frequency {
    @SerialName("always") ALWAYS,
    @SerialName("once") ONCE,
    @SerialName("daily") DAILY,
    @SerialName("every_n") EVERY_N,
    @SerialName("version") VERSION
}
