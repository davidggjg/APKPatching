package io.github.davidggjg.patchwork.engine

import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction
import com.android.tools.smali.dexlib2.iface.instruction.SwitchPayload
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.StringReference

// What the reading of an app and the patches made from it have to agree on: where the things are.

/** Words of a name, whichever way it is written: showRateDialog, show_rate_dialog. */
internal fun wordsOf(name: String): List<String> = name
    .replace(Regex("([a-z0-9])([A-Z])"), "$1 $2").replace(Regex("([A-Z]+)([A-Z][a-z])"), "$1 $2")
    .split(Regex("[^A-Za-z0-9]+")).filter { it.isNotEmpty() }.map { it.lowercase() }

// Things the app shows unasked

private val SHOWING = setOf("show", "display", "open", "launch", "start", "prompt", "request", "maybe", "check", "ask", "present", "try", "load", "create")
private val WINDOWS = setOf("dialog", "popup", "prompt", "sheet", "bottomsheet", "alert", "reminder", "notice", "request", "flow", "if")
private val WAITING = Regex("Ljava/lang/Runnable;|Lkotlin/jvm/functions/|Lkotlin/coroutines/|(Listener|Callback|Action|Handler|Consumer);")

/** What [this] method of the app's own code shows, going by its name, or null. */
internal fun Method.nag(): Nag? {
    if (returnType != "V" || implementation == null || name.startsWith("<")) return null
    val words = wordsOf(name)
    if (words.size < 2 || words.first() !in SHOWING) return null
    // Someone waits to be told how it went, and would wait for good
    if (parameterTypes.any { WAITING.containsMatchIn(it) }) return null
    val rest = words.drop(1).toSet()
    fun has(vararg any: String) = any.any { it in rest }
    val window = rest.any { it in WINDOWS }
    return when {
        "Reward" in definingClass || has("reward", "rewarded", "settings", "setting", "preference", "preferences") -> null
        has("ad", "ads", "interstitial", "admob") -> Nag.ADS
        has("rate", "rating", "review") && (window || has("app", "us", "inapp")) -> Nag.RATE
        has("promo", "promotion", "upsell") -> Nag.PROMO
        has("survey", "nps") || has("feedback") && window -> Nag.SURVEY
        has("update") && window && !has("profile", "password", "status") -> Nag.UPDATE
        "changelog" in rest || rest.containsAll(listOf("whats", "new")) || rest.containsAll(listOf("release", "notes")) -> Nag.NEWS
        else -> null
    }
}

// Yes or no questions

/** What was paid for is no switch to flip, and neither is what keeps the user safe. */
private val HANDS_OFF = Regex(
    "premium|^pro$|paid|^pay|payment|purchas|subscri|licen[sc]|^vip$|unlock|billing|trial|^gold$|^plus$|entitle|donat|^ads?$|adfree|^iap$|^sku|" +
        "^root|tamper|signature|integrity|emulator|^ban|^age$|verif|consent|gdpr|^pin$|^lock|passw|passcode|biometr|fingerprint|^auth|token|secur|^ssl|^cert|encrypt|" +
        "logged|login|signed|^user$|^owner|^admin"
)

/** What an app remembers about itself rather than asks. */
private val MEMORY = Regex(
    "^first|^shown$|^seen$|^done$|finish|complet|migrat|^init|launched|clicked|^sent$|regist|^has$|^was$|already|^never$|^again$|^synced$|^loaded$|^dismiss"
)
private val MEANINGFUL = setOf(
    "enable", "enabled", "disable", "disabled", "show", "hide", "use", "allow", "auto", "feature", "experiment", "experimental", "beta", "debug",
    "dark", "night", "sound", "sounds", "vibrate", "vibration", "fullscreen", "new", "smart", "fast", "quick", "high", "quality", "animation",
    "animations", "gesture", "gestures", "swipe", "zoom", "background", "confirm", "compact", "amoled", "wifi", "autoplay", "preview"
)
private val QUESTION = Regex("^(is|should|can|use|show|enable|allow|supports?)[A-Z]\\w{3,}")

private fun isSwitch(name: String, needsMeaning: Boolean): Boolean {
    val words = wordsOf(name)
    if (name.length !in 5..60 || words.any { HANDS_OFF.containsMatchIn(it) }) return false
    return !needsMeaning || words.any { it in MEANINGFUL } && words.none { MEMORY.containsMatchIn(it) }
}

/** @param result Where the answer is picked up, or null where the whole method is the answer. */
internal class SwitchSite(val id: SwitchId, val default: Boolean, val result: Int?)

/** Every switch [this] method of the app's own code asks for or is. */
internal fun Method.switches(): List<SwitchSite> {
    val code = implementation?.instructions?.toList() ?: return emptyList()
    constant(code)?.let { answer ->
        // One that belongs to an object mostly answers for its kind, as Android or a parent wants to know it
        val isAlone = AccessFlags.STATIC.isSet(accessFlags) && parameterTypes.isEmpty()
        return if (isAlone && QUESTION.containsMatchIn(name) && isSwitch(name, true))
            listOf(SwitchSite(SwitchId(SwitchId.Origin.CODE, "$definingClass->$name"), answer, null)) else emptyList()
    }
    var targets: Set<Int>? = null
    return code.mapIndexedNotNull { index, call ->
        val origin = call.asksFor() ?: return@mapIndexedNotNull null
        val result = code.getOrNull(index + 1)?.takeIf { it.opcode == Opcode.MOVE_RESULT } ?: return@mapIndexedNotNull null
        check(result is OneRegisterInstruction)
        val jumps = targets ?: jumpTargets(code).also { targets = it }
        val registers = call.registers()
        val name = ((code.valueOf(registers[1], index, jumps) as? ReferenceInstruction)?.reference as? StringReference)?.string
            ?: return@mapIndexedNotNull null
        // The server is asked without saying what holds until it answers, which is no
        val default = if (origin == SwitchId.Origin.SERVER) false
        else (code.valueOf(registers[2], index, jumps) as? NarrowLiteralInstruction)?.let { it.narrowLiteral != 0 } ?: return@mapIndexedNotNull null
        if (isSwitch(name, origin == SwitchId.Origin.SETTING)) SwitchSite(SwitchId(origin, name), default, index + 1) else null
    }
}

/** What the method always answers, when that is all it does. */
private fun Method.constant(code: List<Instruction>): Boolean? {
    if (returnType != "Z" || code.size != 2 || code[1].opcode != Opcode.RETURN) return null
    return (code[0] as? NarrowLiteralInstruction)?.let { it.narrowLiteral != 0 }
}

private fun Instruction.asksFor(): SwitchId.Origin? {
    if (this !is ReferenceInstruction) return null
    val call = reference as? MethodReference ?: return null
    if (call.name != "getBoolean" || call.returnType != "Z") return null
    val parameters = call.parameterTypes.joinToString("")
    return when (call.definingClass) {
        "Landroid/content/SharedPreferences;" -> SwitchId.Origin.SETTING.takeIf { parameters == "Ljava/lang/String;Z" }
        "Lcom/google/firebase/remoteconfig/FirebaseRemoteConfig;" -> SwitchId.Origin.SERVER.takeIf { parameters == "Ljava/lang/String;" }
        else -> null
    }
}

private fun Instruction.registers(): List<Int> = when (this) {
    is FiveRegisterInstruction -> listOf(registerC, registerD, registerE, registerF, registerG).take(registerCount)
    is RegisterRangeInstruction -> List(registerCount) { startRegister + it }
    else -> emptyList()
}

/** The one instruction that gives [register] its value at [index], or null when it depends on the way there. */
private fun List<Instruction>.valueOf(register: Int, index: Int, jumps: Set<Int>): Instruction? {
    if (index in jumps) return null
    for (i in index - 1 downTo 0) {
        val instruction = this[i]
        if (instruction.opcode.setsRegister() && instruction is OneRegisterInstruction) {
            val written = instruction.registerA
            if (written == register || instruction.opcode.setsWideRegister() && written + 1 == register) return instruction.takeIf { written == register }
        }
        if (i in jumps || !instruction.opcode.canContinue()) return null
    }
    return null
}

/** The instructions that are jumped to, by index. */
private fun Method.jumpTargets(code: List<Instruction>): Set<Int> {
    val byAddress = HashMap<Int, Int>(code.size * 2)
    var address = 0
    val addresses = IntArray(code.size) { index -> address.also { byAddress[it] = index; address += code[index].codeUnits } }
    val targets = HashSet<Int>()
    code.forEachIndexed { index, instruction ->
        if (instruction !is OffsetInstruction) return@forEachIndexed
        val target = addresses[index] + instruction.codeOffset
        when (instruction.opcode) {
            Opcode.PACKED_SWITCH, Opcode.SPARSE_SWITCH -> {
                val table = byAddress[target]?.let { code[it] } as? SwitchPayload
                table?.switchElements?.forEach { case -> byAddress[addresses[index] + case.offset]?.let(targets::add) }
            }
            Opcode.FILL_ARRAY_DATA -> {}
            else -> byAddress[target]?.let(targets::add)
        }
    }
    implementation?.tryBlocks?.forEach { block -> block.exceptionHandlers.forEach { byAddress[it.handlerCodeAddress]?.let(targets::add) } }
    return targets
}

// Screens that cannot be captured

internal const val FLAG_SECURE = 0x2000

private val SECURING = setOf("Landroid/view/Window;->addFlags(I)V", "Landroid/view/Window;->setFlags(II)V", "Landroid/view/SurfaceView;->setSecure(Z)V")

/** The calls that can keep a screen from being captured. */
internal fun Instruction.secures(): MethodReference? {
    if (opcode != Opcode.INVOKE_VIRTUAL && opcode != Opcode.INVOKE_VIRTUAL_RANGE) return null
    val call = (this as ReferenceInstruction).reference as? MethodReference ?: return null
    return call.takeIf { "${it.definingClass}->${it.name}${it.parameterTypes.joinToString("", "(", ")")}${it.returnType}" in SECURING }
}

internal fun Method.secures(): Boolean {
    val code = implementation?.instructions?.toList() ?: return false
    val calls = code.indices.filter { code[it].secures() != null }
    if (calls.isEmpty()) return false
    val jumps = jumpTargets(code)
    return calls.any { index ->
        val value = (code.valueOf(code[index].registers()[1], index, jumps) as? NarrowLiteralInstruction)?.narrowLiteral
        when {
            code[index].secures()!!.name == "setSecure" -> value != 0
            value != null -> value and FLAG_SECURE != 0
            else -> code.any { it is NarrowLiteralInstruction && it.narrowLiteral == FLAG_SECURE }
        }
    }
}
