package io.github.davidggjg.patchwork.engine

/** Popups as code: the page that looks like a popup of the editor, and what comes back from elsewhere. */
object PopupCode {
    /**
     * [popup] as a web page of its own, written to be read and changed by hand. The sizes and colors are
     * those `DialogRenderer.java` of the hook module draws with.
     */
    fun of(popup: Popup): String {
        val rtl = isRtl(popup.title + popup.message)
        val accent = popup.accent.ifEmpty { "#2B4373" }
        val sheet = popup.type == PopupType.SHEET
        val banner = popup.type == PopupType.BANNER || popup.type == PopupType.TOAST
        val cover = popup.imageStyle == ImageStyle.COVER && !banner
        val image = if (popup.image.isEmpty()) "" else "    <img class=\"${if (cover) "cover" else "icon"}\" src=\"image\" alt=\"\">\n"
        val theme = when (popup.theme) {
            PopupTheme.AUTO -> "if (Popup.dark()) document.documentElement.classList.add('dark');"
            PopupTheme.DARK -> "document.documentElement.classList.add('dark');"
            PopupTheme.LIGHT -> ""
        }
        val backdrop = if (popup.cancelable) " onclick=\"if (event.target === this) Popup.close()\"" else ""
        val buttons = popup.buttons.mapIndexed { index, button ->
            "      <button${if (index == 0) "" else " class=\"second\""} onclick=\"${button.code().escaped()}\">${button.text.escaped()}</button>\n"
        }.joinToString("")
        return """
<!DOCTYPE html>
<html dir="${if (rtl) "rtl" else "ltr"}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<style>
  :root {
    --accent: $accent;
    --card: #FFFFFF;
    --title: #161C2B;
    --text: #4C566B;
    --behind: ${if (banner) "transparent" else "rgba(0, 0, 0, 0.6)"};
    --width: ${if (sheet) 560 else 400}px;
    --round: ${if (banner) 20 else 28}px;
  }
  .dark { --card: #1C2333; --title: #EDF0F7; --text: #B3BCD0; }

  * { box-sizing: border-box; margin: 0; -webkit-tap-highlight-color: transparent; }
  body {
    height: 100vh; display: flex; justify-content: center;
    align-items: ${if (sheet) "flex-end" else if (banner) "flex-start" else "center"};
    padding: ${if (sheet) "0" else "24px 20px"};
    background: var(--behind); font-family: sans-serif;
  }
  .card {
    width: 100%; max-width: var(--width); max-height: 100%; overflow: auto;
    background: var(--card); border-radius: ${if (sheet) "var(--round) var(--round) 0 0" else "var(--round)"};
  }
  .inside { padding: ${if (banner) "14px 16px" else "24px"}; }
  .cover { display: block; width: 100%; height: 168px; object-fit: cover; }
  .icon { width: ${if (banner) 40 else 60}px; height: ${if (banner) 40 else 60}px; margin: ${if (banner) "14px 16px 0" else "24px 24px 0"}; border-radius: 16px; object-fit: cover; }
  h1 { font-size: ${if (banner) 16 else 21}px; font-weight: 700; color: var(--title); }
  p { font-size: ${if (banner) 14 else 16}px; line-height: 1.5; color: var(--text); margin-top: ${if (banner) 4 else 10}px; white-space: pre-line; }
  a { color: var(--accent); }
  .buttons { display: flex; gap: 8px; margin-top: 20px; }
  button {
    flex: 1; height: 48px; padding: 0 12px; border: 0; border-radius: 14px;
    background: var(--accent); color: #FFFFFF; font-size: 15px; font-weight: 500;
  }
  button.second { background: transparent; color: var(--accent); border: 1px solid var(--accent); }
</style>
</head>
<body$backdrop>
  <div class="card">
$image    <div class="inside">
""".trimStart() + (if (popup.title.isEmpty()) "" else "      <h1>${popup.title.escaped()}</h1>\n") +
            (if (popup.message.isEmpty()) "" else "      <p>${popup.message.escaped()}</p>\n") +
            (if (buttons.isEmpty()) "" else "      <div class=\"buttons\">\n" + buttons.prependIndent("  ").trimEnd(' ') + "      </div>\n") +
            """
    </div>
  </div>
  <script>
    $theme${if (banner) "\n    setTimeout(function () { Popup.close(); }, ${popup.duration * 1000});" else ""}
  </script>
</body>
</html>
""".trimStart('\n')
    }

    /**
     * The code in [text], which may be the answer of a chat with a few words around it.
     * Null when there is none.
     */
    fun from(text: String): String? {
        val fenced = FENCE.findAll(text).map { it.groupValues[1] }.filter { TAG.containsMatchIn(it) }.maxByOrNull { it.length }
        val code = fenced ?: text
        val start = START.find(code)?.range?.first ?: TAG.find(code)?.range?.first ?: return null
        val end = code.lastIndexOf("</html>", ignoreCase = true).takeIf { it > start }?.plus("</html>".length) ?: code.length
        return code.substring(start, end).trim()
    }

    private fun PopupButton.code(): String = when (action) {
        ButtonAction.DISMISS -> "Popup.close()"
        ButtonAction.URL -> "Popup.open(${value.quoted()}); Popup.close()"
        ButtonAction.COPY -> "Popup.copy(${value.quoted()}); Popup.close()"
        ButtonAction.SHARE -> "Popup.share(${value.quoted()}); Popup.close()"
        ButtonAction.NEVER -> "Popup.never()"
        ButtonAction.EXIT -> "Popup.exit()"
    }

    private fun String.quoted() = "'" + replace("\\", "\\\\").replace("'", "\\'").replace("\n", "\\n").replace("\r", "") + "'"

    private fun String.escaped() = replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun isRtl(text: String): Boolean = text.firstOrNull { it.isLetter() }?.let {
        it.directionality == CharDirectionality.RIGHT_TO_LEFT || it.directionality == CharDirectionality.RIGHT_TO_LEFT_ARABIC
    } == true

    private val FENCE = Regex("```[a-zA-Z]*\\s*\\n(.*?)```", RegexOption.DOT_MATCHES_ALL)
    private val START = Regex("<!doctype html|<html", RegexOption.IGNORE_CASE)
    private val TAG = Regex("<(?:[a-zA-Z][a-zA-Z0-9]*)(?:\\s[^>]*)?>")
}
