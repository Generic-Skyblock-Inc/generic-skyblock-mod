package dev.gsm.features.dungeons.waterboard

internal class WaterBoardGeometry private constructor(
    val rotation: String,
    val open: IntArray,
    val slotCell: IntArray,
    val slotLever: IntArray,
) {
    val w = X1 - X0 + 1
    val h = Y1 - Y0 + 1
    val source = cell(15, 82)
    val outletCell = IntArray(OUTLET_X.size) { cell(OUTLET_X[it], 58) }

    val horizontal: IntArray
    val setOrder: IntArray
    val notifyOrder: IntArray

    init {
        val plus = when (rotation) {
            "NORTH" -> 'W'
            "WEST" -> 'S'
            "SOUTH" -> 'E'
            "EAST" -> 'N'
            else -> error("rotation $rotation")
        }
        val minus = mapOf('N' to 'S', 'S' to 'N', 'E' to 'W', 'W' to 'E').getValue(plus)
        fun rel(f: Char): Int? = when (f) {
            plus -> 1
            minus -> -1
            else -> null
        }
        horizontal = "NESW".mapNotNull(::rel).toIntArray()
        setOrder = "NSWE".mapNotNull(::rel).toIntArray()
        notifyOrder = "WEDUNS".mapNotNull { f ->
            when (f) {
                'D' -> -w
                'U' -> w
                else -> rel(f)
            }
        }.toIntArray()
    }

    fun cell(x: Int, y: Int): Int = (y - Y0) * w + (x - X0)
    fun x(c: Int): Int = c % w + X0
    fun y(c: Int): Int = c / w + Y0
    fun slotAt(c: Int): Int = slotCell.indexOf(c)

    fun turned(rot: String) = WaterBoardGeometry(rot, open, slotCell, slotLever)

    companion object {
        const val X0 = 4
        const val X1 = 26
        const val Y0 = 56
        const val Y1 = 83
        const val BX0 = 5
        const val BX1 = 25
        const val BY0 = 57
        const val BY1 = 80
        const val PLANE_Z = 26
        val OUTLET_X = intArrayOf(24, 20, 15, 10, 6)
        val COLORS = arrayOf("purple", "orange", "blue", "green", "red")
        val GATE_Z = intArrayOf(19, 18, 17, 16, 15)
        val LEVERS = arrayOf("quartz", "gold", "coal", "diamond", "emerald", "clay", "water")
        val LEVER_POS = arrayOf(
            intArrayOf(20, 61, 20),
            intArrayOf(20, 61, 15),
            intArrayOf(20, 61, 10),
            intArrayOf(10, 61, 20),
            intArrayOf(10, 61, 15),
            intArrayOf(10, 61, 10),
            intArrayOf(15, 60, 5),
        )
        const val SLOT_CHARS = "QGCDET"

        fun parse(rows: List<String>, rotation: String): Pair<WaterBoardGeometry, BooleanArray> {
            require(rows.size == BY1 - BY0 + 1 && rows.all { it.length == BX1 - BX0 + 1 }) { "board rows" }
            val w = X1 - X0 + 1
            fun c(x: Int, y: Int) = (y - Y0) * w + (x - X0)
            val open = ArrayList<Int>()
            val slots = ArrayList<Int>()
            val levers = ArrayList<Int>()
            val inn = ArrayList<Boolean>()
            for ((i, row) in rows.withIndex()) {
                val y = BY1 - i
                for ((j, ch) in row.withIndex()) {
                    val x = BX0 + j
                    when {
                        ch == '.' -> if (y <= 78 || x == 15) open += c(x, y)
                        ch.uppercaseChar() in SLOT_CHARS -> {
                            slots += c(x, y)
                            levers += SLOT_CHARS.indexOf(ch.uppercaseChar())
                            inn += ch.isUpperCase()
                        }
                    }
                }
            }
            for (y in 79..81) if (c(15, y) !in open) open += c(15, y)
            return WaterBoardGeometry(rotation, open.toIntArray(), slots.toIntArray(), levers.toIntArray()) to inn.toBooleanArray()
        }
    }
}
