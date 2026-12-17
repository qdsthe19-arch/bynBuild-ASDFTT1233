package com.dolphinbot.bot

/**
 * لغة السكربت البسيطة (سطر لكل أمر):
 *
 *   tap X Y                      نقرة بإحداثيات الشاشة
 *   swipe X1 Y1 X2 Y2 [MS]       سحب
 *   wait MS                      انتظار
 *   tapimg NAME [TIMEOUT] [THR]  ينتظر ظهور الصورة وينقر عليها (TIMEOUT بالمللي ثانية، THR من 0 إلى 1)
 *   waitimg NAME [TIMEOUT] [THR] ينتظر ظهور الصورة بدون نقر
 *   if NAME [THR] ... else ... end        إذا الصورة ظاهرة الآن
 *   ifnot NAME [THR] ... else ... end     إذا الصورة مو ظاهرة
 *   repeat N ... end             كرر N مرة
 *   forever ... end              كرر للأبد (لحد ما توقف البوت أو تستخدم break)
 *   break                        اطلع من أقرب تكرار
 *   stop                         أوقف السكربت كله
 *   log TEXT                     اكتب رسالة بالسجل
 *   # تعليق
 */

class ScriptParseException(val lineNo: Int, message: String) : Exception("سطر $lineNo: $message")

/** يُرمى لإيقاف السكربت (من زر الإيقاف أو أمر stop). */
class StopException : RuntimeException()

sealed class Node {
    abstract val line: Int
}

data class Cmd(override val line: Int, val name: String, val args: List<String>) : Node()

data class Block(
    override val line: Int,
    val kind: String,
    val args: List<String>,
    val body: MutableList<Node> = mutableListOf(),
    val elseBody: MutableList<Node> = mutableListOf()
) : Node()

object ScriptParser {

    private val blockKinds = setOf("repeat", "forever", "if", "ifnot")

    // اسم الأمر -> (أقل عدد وسائط، أكثر عدد وسائط)
    private val simple = mapOf(
        "tap" to (2 to 2),
        "swipe" to (4 to 5),
        "wait" to (1 to 1),
        "tapimg" to (1 to 3),
        "waitimg" to (1 to 3),
        "break" to (0 to 0),
        "stop" to (0 to 0),
        "log" to (0 to Int.MAX_VALUE)
    )

    private val blockArgs = mapOf(
        "repeat" to (1 to 1),
        "forever" to (0 to 0),
        "if" to (1 to 2),
        "ifnot" to (1 to 2)
    )

    private val numericArgs = mapOf(
        "tap" to listOf(0, 1),
        "swipe" to listOf(0, 1, 2, 3, 4),
        "wait" to listOf(0),
        "repeat" to listOf(0)
    )

    fun parse(text: String): List<Node> {
        val root = mutableListOf<Node>()
        // كل عنصر: الـ Block المفتوح + هل نحن داخل else
        val stack = ArrayList<Pair<Block, BooleanArray>>()

        fun current(): MutableList<Node> {
            if (stack.isEmpty()) return root
            val (b, inElse) = stack.last()
            return if (inElse[0]) b.elseBody else b.body
        }

        text.lines().forEachIndexed { idx, raw ->
            val lineNo = idx + 1
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#")) return@forEachIndexed

            val parts = line.split(Regex("\\s+"))
            val name = parts[0].lowercase()
            val args = parts.drop(1)

            when {
                name == "end" -> {
                    if (stack.isEmpty()) throw ScriptParseException(lineNo, "end بدون بداية")
                    stack.removeAt(stack.size - 1)
                }
                name == "else" -> {
                    if (stack.isEmpty()) throw ScriptParseException(lineNo, "else بدون if")
                    val (b, inElse) = stack.last()
                    if (b.kind != "if" && b.kind != "ifnot")
                        throw ScriptParseException(lineNo, "else مسموح فقط داخل if/ifnot")
                    if (inElse[0]) throw ScriptParseException(lineNo, "else مكرر")
                    inElse[0] = true
                }
                name in blockKinds -> {
                    check(name, args, blockArgs.getValue(name), lineNo)
                    val b = Block(lineNo, name, args)
                    current().add(b)
                    stack.add(b to booleanArrayOf(false))
                }
                name in simple -> {
                    check(name, args, simple.getValue(name), lineNo)
                    current().add(Cmd(lineNo, name, args))
                }
                else -> throw ScriptParseException(lineNo, "أمر غير معروف: $name")
            }
        }

        if (stack.isNotEmpty()) {
            throw ScriptParseException(stack.last().first.line, "ناقص end لإغلاق ${stack.last().first.kind}")
        }
        return root
    }

    private fun check(name: String, args: List<String>, range: Pair<Int, Int>, lineNo: Int) {
        if (args.size < range.first || args.size > range.second) {
            throw ScriptParseException(lineNo, "عدد الوسائط غلط للأمر $name")
        }
        numericArgs[name]?.forEach { i ->
            if (i < args.size && args[i].toIntOrNull() == null) {
                throw ScriptParseException(lineNo, "الوسيط '${args[i]}' لازم يكون رقم")
            }
        }
        if (name == "repeat" && (args[0].toInt() < 0)) {
            throw ScriptParseException(lineNo, "العدد لازم يكون موجب")
        }
    }
}

/** اللي ينفّذ فعليًا على الجهاز. يُمرَّر للـ ScriptRunner. */
interface BotActions {
    fun tap(x: Int, y: Int)
    fun swipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long)

    /** يلتقط شاشة جديدة ويبحث عن القالب. يرجع مركزه أو null. */
    fun find(template: String, threshold: Double): Pair<Int, Int>?

    /** انتظار قابل للإيقاف: يرمي StopException إذا انطلب الإيقاف. */
    fun sleep(ms: Long)

    fun log(message: String)
}

class ScriptRunner(private val a: BotActions) {

    private enum class Flow { NEXT, BREAK }

    companion object {
        const val DEFAULT_THRESHOLD = 0.85
        const val POLL_MS = 300L
    }

    /** ينفّذ السكربت لحد ما ينتهي أو يُطلب الإيقاف. */
    fun run(nodes: List<Node>) {
        try {
            exec(nodes)
        } catch (_: StopException) {
            // إيقاف عادي
        }
    }

    private fun exec(nodes: List<Node>): Flow {
        for (n in nodes) {
            when (n) {
                is Cmd -> if (execCmd(n) == Flow.BREAK) return Flow.BREAK
                is Block -> if (execBlock(n) == Flow.BREAK) return Flow.BREAK
            }
        }
        return Flow.NEXT
    }

    private fun execBlock(b: Block): Flow {
        when (b.kind) {
            "repeat" -> {
                repeat(b.args[0].toInt()) {
                    if (exec(b.body) == Flow.BREAK) return Flow.NEXT
                    a.sleep(10)
                }
            }
            "forever" -> {
                while (true) {
                    if (exec(b.body) == Flow.BREAK) return Flow.NEXT
                    a.sleep(10) // حتى ما يلف بسرعة جنونية لو الجسم فاضي
                }
            }
            "if", "ifnot" -> {
                val found = a.find(b.args[0], threshold(b.args.getOrNull(1))) != null
                val cond = if (b.kind == "if") found else !found
                // break داخل if يطلع من التكرار اللي حواليه
                return exec(if (cond) b.body else b.elseBody)
            }
        }
        return Flow.NEXT
    }

    private fun execCmd(c: Cmd): Flow {
        val g = c.args
        when (c.name) {
            "tap" -> a.tap(g[0].toInt(), g[1].toInt())
            "swipe" -> a.swipe(
                g[0].toInt(), g[1].toInt(), g[2].toInt(), g[3].toInt(),
                (g.getOrNull(4)?.toLong() ?: 300L)
            )
            "wait" -> a.sleep(g[0].toLong())
            "tapimg", "waitimg" -> {
                val timeout = g.getOrNull(1)?.toLongOrNull() ?: 0L
                val thr = threshold(g.getOrNull(2))
                val pos = poll(g[0], timeout, thr)
                if (pos == null) {
                    a.log("ما لقيت ${g[0]} (سطر ${c.line})")
                } else if (c.name == "tapimg") {
                    a.tap(pos.first, pos.second)
                }
            }
            "log" -> a.log(g.joinToString(" "))
            "break" -> return Flow.BREAK
            "stop" -> throw StopException()
        }
        return Flow.NEXT
    }

    private fun poll(name: String, timeoutMs: Long, thr: Double): Pair<Int, Int>? {
        var waited = 0L
        while (true) {
            a.find(name, thr)?.let { return it }
            if (waited >= timeoutMs) return null
            a.sleep(POLL_MS)
            waited += POLL_MS
        }
    }

    private fun threshold(s: String?): Double =
        s?.toDoubleOrNull()?.coerceIn(0.3, 0.99) ?: DEFAULT_THRESHOLD
}
