package dev.gsm.features.dungeons.waterboard

import dev.gsm.GsmMod
import dev.gsm.features.dungeons.DungeonPuzzles
import dev.gsm.features.dungeons.RoomFrame
import dev.gsm.features.dungeons.RoomPos
import dev.gsm.features.dungeons.RoomPuzzleLogic.Lever
import dev.gsm.util.ClientFeedback
import dev.gsm.util.WorldRenderUtil
import net.minecraft.client.Minecraft
import net.minecraft.client.multiplayer.ClientLevel
import net.minecraft.core.BlockPos
import net.minecraft.gizmos.GizmoPrimitives
import net.minecraft.gizmos.TextGizmo
import net.minecraft.sounds.SoundEvents
import net.minecraft.util.ARGB
import net.minecraft.world.level.block.Block
import net.minecraft.world.level.block.Blocks
import net.minecraft.world.level.block.LeverBlock
import net.minecraft.world.level.block.LiquidBlock
import net.minecraft.world.level.block.state.BlockState
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlin.random.Random

internal object DynamicWaterBoard {
    private class Ev(val ms: Double, val kind: Int, val a: Int, val b: Int)

    private class Planned(val plan: WaterPlan, val rest: List<WaterFlip>, val old: WaterPlan?)

    private const val CELL = 0
    private const val LEVER = 1
    private const val GATE = 2

    private val inbox = ConcurrentLinkedQueue<Ev>()
    @Volatile
    private var activeFrame: RoomFrame? = null
    private val leverPowered = arrayOfNulls<Boolean>(7)

    private var geo: WaterBoardGeometry? = null
    private var tracker: WaterBoardTracker? = null
    private var todo: MutableList<WaterFlip> = ArrayList()
    private var solveAt = WaterSim.NONE
    private var windowOf: Map<WaterFlip, IntRange> = emptyMap()
    private var jobArrivals = 0
    private var held = false
    private var jobUntouched = false
    private var lastGates = -1
    private var seenFlips = 0
    private var job: Future<Planned>? = null
    private var jobBase: WaterSim? = null
    private var jobCommitted: List<WaterFlip> = emptyList()
    private var dirty = true
    private var lastPlanMs = 0.0
    private var failedSearches = 0
    private var failedSource = false
    private var layout = -1
    private var planFor: WaterObjective? = null
    private var dinged: WaterFlip? = null
    private var clickTicks = -1.0
    private val clickMs = DoubleArray(7) { Double.NaN }
    private val spacing = WaterBoardPlanner.Spacing()
    private val planner = WaterBoardPlanner(spacing)
    private val coordinator = Executors.newSingleThreadExecutor { r ->
        Thread(r, "gsm-waterboard").apply { isDaemon = true }
    }

    init {
        coordinator.execute { WaterBoardPlanTable.load() }
    }

    fun reset() {
        activeFrame = null
        geo = null
        tracker = null
        todo = ArrayList()
        solveAt = WaterSim.NONE
        windowOf = emptyMap()
        seenFlips = 0
        job?.cancel(true)
        job = null
        jobBase = null
        dirty = true
        inbox.clear()
        leverPowered.fill(null)
        failedSearches = 0
        clickMs.fill(Double.NaN)
        layout = -1
        planFor = null
        dinged = null
        held = false
        jobUntouched = false
        lastGates = -1
    }

    fun isTracking(frame: RoomFrame): Boolean = activeFrame == frame && tracker != null

    fun nextLever(): Lever? = todo.firstOrNull()?.lever?.let(::leverByIndex)

    fun onBlockUpdate(pos: BlockPos, state: BlockState) {
        val f = activeFrame ?: return
        val rel = f.relative(RoomPos(pos.x, pos.y, pos.z))
        val x = rel.x
        val y = rel.y
        val z = rel.z
        if (z == WaterBoardGeometry.PLANE_Z && x in WaterBoardGeometry.BX0..WaterBoardGeometry.BX1 && y in WaterBoardGeometry.BY0..82) {
            inbox.add(Ev(nowMs(), CELL, cellIndex(x, y), blockView(state)))
            return
        }
        if (state.`is`(Blocks.LEVER)) {
            for (i in WaterBoardGeometry.LEVER_POS.indices) {
                val p = WaterBoardGeometry.LEVER_POS[i]
                if (x == p[0] && y == p[1] && z == p[2]) {
                    val pw = state.getValue(LeverBlock.POWERED)
                    if (leverPowered[i] != null && leverPowered[i] != pw) inbox.add(Ev(nowMs(), LEVER, i, 0))
                    leverPowered[i] = pw
                    return
                }
            }
        }
        if (x == 15 && y == 56) {
            val o = WaterBoardGeometry.GATE_Z.indexOf(z)
            if (o >= 0) inbox.add(Ev(nowMs(), GATE, o, if (state.isAir) 0 else 1))
        }
    }

    fun onLeverClicked(pos: BlockPos) {
        val f = activeFrame ?: return
        val rel = f.relative(RoomPos(pos.x, pos.y, pos.z))
        for (i in WaterBoardGeometry.LEVER_POS.indices) {
            val p = WaterBoardGeometry.LEVER_POS[i]
            if (p[0] == rel.x && p[1] == rel.y && p[2] == rel.z) clickMs[i] = nowMs()
        }
    }

    fun tick(level: ClientLevel, frame: RoomFrame) {
        if (activeFrame != frame) {
            reset()
            activeFrame = frame
        }
        if (tracker == null) {
            for (i in WaterBoardGeometry.LEVER_POS.indices) {
                val st = level.getBlockState(toWorld(frame, WaterBoardGeometry.LEVER_POS[i]))
                leverPowered[i] = if (st.`is`(Blocks.LEVER)) st.getValue(LeverBlock.POWERED) else null
            }
            val read = readBoard(level, frame) ?: return
            geo = read.first
            tracker = WaterBoardTracker(read.first, read.second, nowMs())
            inbox.clear()
            dirty = true
        }
        val tr = tracker ?: return
        while (true) {
            val e = inbox.poll() ?: break
            when (e.kind) {
                CELL -> tr.cell(e.ms, e.a, e.b)
                LEVER -> {
                    leverPacket(tr, e)
                    dirty = true
                }
                GATE -> Unit
            }
        }
        val now = nowMs()
        tr.advance(now)
        val gates = readGates(level, frame)
        if (gates != null) {
            if (gates != lastGates) {
                lastGates = gates
                dirty = true
                if (held) {
                    todo = ArrayList()
                    solveAt = WaterSim.NONE
                    windowOf = emptyMap()
                    held = false
                }
            }
            tr.gates(now, gates, untouched(tr))
        }
        val obj = currentObjective()
        if (planFor != null && planFor != obj) {
            todo = ArrayList()
            solveAt = WaterSim.NONE
            windowOf = emptyMap()
            job?.cancel(true)
            job = null
            dirty = true
        }
        managePlan(tr, now, frame, obj)
        ding(tr)
    }

    fun render(primitives: GizmoPrimitives, frame: RoomFrame, eye: Vec3) {
        if (activeFrame != frame) return
        val tr = tracker ?: return
        val now = clickTick(tr)
        if (DungeonPuzzles.waterShowSim.value) drawSim(primitives, frame, tr)
        if (todo.isEmpty()) return
        fun worldPos(lever: Int): BlockPos = toWorld(frame, WaterBoardGeometry.LEVER_POS[lever])
        fun center(lever: Int): Vec3 = Vec3.atCenterOf(worldPos(lever))

        val firstPos = worldPos(todo[0].lever)
        val firstColor = ARGB.opaque(DungeonPuzzles.waterFirstColor.value)
        WorldRenderUtil.emitBlockBox(primitives, firstPos.x, firstPos.y, firstPos.z, firstColor, ARGB.color(0x40, firstColor))
        val secondLever = todo.getOrNull(1)?.lever?.takeIf { it != todo[0].lever }
        val secondColor = ARGB.opaque(DungeonPuzzles.waterSecondColor.value)
        if (secondLever != null) {
            val secondPos = worldPos(secondLever)
            WorldRenderUtil.emitBlockBox(primitives, secondPos.x, secondPos.y, secondPos.z, secondColor, ARGB.color(0x30, secondColor))
        }
        if (DungeonPuzzles.waterTracer.value) {
            WorldRenderUtil.emitPolyline(primitives, listOf(eye, center(todo[0].lever)), firstColor)
            if (secondLever != null) {
                WorldRenderUtil.emitPolyline(primitives, listOf(center(todo[0].lever), center(secondLever)), secondColor)
            }
        }

        val from = if (held) todo[0].tick else now
        val stacked = IntArray(7)
        for (fl in todo) {
            val p = worldPos(fl.lever)
            val ticks = fl.tick - from
            val ready = ticks <= 0
            val text = if (ready) "CLICK ME!" else "${seconds(ticks)}s"
            val tint = if (ready) 0xFF55FF55.toInt() else 0xFFFFFF55.toInt()
            primitives.addText(
                Vec3(p.x + 0.5, p.y + 1.5 + 0.5 * stacked[fl.lever]++, p.z + 0.5),
                text,
                TextGizmo.Style.forColorAndCentered(tint).withScale(1f),
            )
        }
        if (solveAt != WaterSim.NONE) {
            val top = toWorld(frame, intArrayOf(15, 80, 25))
            val left = if (held) solveAt - todo[0].tick else solveAt - tr.now(nowMs())
            primitives.addText(
                Vec3(top.x + 0.5, top.y + 0.5, top.z + 0.5),
                "solved in ${seconds(maxOf(0, left))}s",
                TextGizmo.Style.forColorAndCentered(0xFF55FFFF.toInt()).withScale(1.15f),
            )
        }
    }

    private fun drawSim(primitives: GizmoPrimitives, frame: RoomFrame, tr: WaterBoardTracker) {
        val s = tr.head
        val g = tr.geo
        val aqua = 0xFF55FFFF.toInt()
        for (c in s.cells.indices) {
            val v = s.cells[c]
            if (v < 0) continue
            val p = toWorld(frame, intArrayOf(g.x(c), g.y(c), WaterBoardGeometry.PLANE_Z))
            val h = if (v and 15 >= 8 || v and 15 == 0) 0.9 else 0.9 * (8 - (v and 15)) / 8.0
            WorldRenderUtil.emitBox(
                primitives,
                AABB(p.x + 0.2, p.y.toDouble(), p.z + 0.2, p.x + 0.8, p.y + h, p.z + 0.8),
                aqua,
                lineWidth = 1.5f,
            )
        }
    }

    private fun currentObjective(): WaterObjective = WaterObjective.of(DungeonPuzzles.waterObjective.value)

    private fun nowMs(): Double = System.nanoTime() / 1e6

    private fun untouched(tr: WaterBoardTracker): Boolean =
        tr.arrivals.isEmpty() && !tr.head.moving() && tr.head.cells.none { it >= 0 }

    private fun shift(d: Int) {
        if (d == 0 || todo.isEmpty()) return
        todo = todo.mapTo(ArrayList()) { WaterFlip(it.tick + d, it.lever) }
        windowOf = windowOf.entries.associate { (f, w) -> WaterFlip(f.tick + d, f.lever) to w }
        if (solveAt != WaterSim.NONE) solveAt += d
    }

    private fun startingAt(flips: List<WaterFlip>, t: Int): List<WaterFlip> =
        if (flips.isEmpty()) flips else flips.map { WaterFlip(it.tick - flips[0].tick + t, it.lever) }

    private fun blockView(s: BlockState): Int = when {
        s.`is`(Blocks.WATER) -> s.getValue(LiquidBlock.LEVEL)
        s.isAir -> WaterSim.AIR
        else -> WaterSim.SOLID
    }

    private fun ding(tr: WaterBoardTracker) {
        if (!DungeonPuzzles.waterClickSound.value || held) return
        val next = todo.firstOrNull() ?: return
        if (next == dinged) return
        if (next.tick - clickTick(tr) <= 0) {
            dinged = next
            ClientFeedback.playSound(SoundEvents.NOTE_BLOCK_PLING.value(), volume = 1f, pitch = 2f)
        }
    }

    private fun leverPacket(tr: WaterBoardTracker, e: Ev) {
        tr.lever(e.ms, e.a)
        val c = clickMs[e.a]
        if (!c.isNaN() && e.ms - c in 0.0..1500.0) {
            val d = tr.now(e.ms) - tr.now(c).toDouble()
            clickTicks = if (clickTicks < 0) d else 0.7 * clickTicks + 0.3 * d
            clickMs[e.a] = Double.NaN
        }
    }

    private fun latencyTicks(): Double =
        if (clickTicks >= 0) clickTicks else (GsmMod.ping.lastPingMs ?: 100) / 50.0 + 1.0

    private fun clickTick(tr: WaterBoardTracker): Int = tr.now(nowMs()) + latencyTicks().roundToInt()

    private fun seconds(ticks: Int): String {
        val c = ticks * 5
        return "${c / 100}.${c / 10 % 10}${c % 10}"
    }

    private fun fromTable(tr: WaterBoardTracker, now: Double, obj: WaterObjective) {
        val p = WaterBoardPlanTable.lookup(layout, tr.geo.rotation, tr.head.closed, obj)?.at(clickTick(tr)) ?: return
        todo = p.flips.toMutableList()
        solveAt = p.solvedAt
        windowOf = p.flips.zip(p.window).toMap()
        planFor = obj
        dirty = false
        lastPlanMs = now
    }

    private fun managePlan(tr: WaterBoardTracker, now: Double, frame: RoomFrame, obj: WaterObjective) {
        val arr = tr.arrivals
        if (arr.size != seenFlips) {
            if (seenFlips == 0 && held && todo.isNotEmpty()) shift(arr[0].first - todo[0].tick)
            held = false
            for (i in seenFlips until arr.size) {
                val (t, lv) = arr[i]
                val k = todo.indexOfFirst { it.lever == lv && abs(it.tick - t) <= 40 }
                if (k >= 0) todo.removeAt(k)
            }
            seenFlips = arr.size
            dirty = true
            failedSearches = 0
        }
        if (failedSearches > 0 && tr.head.sourceOn != failedSource) failedSearches = 0
        val j = job
        if (j != null && j.isDone) {
            job = null
            val p = runCatching { j.get() }.getOrNull()
            val base = jobBase
            if (p != null && base != null && jobArrivals == arr.size) {
                adopt(p, base)
                if (solveAt == WaterSim.NONE) {
                    failedSearches++
                    failedSource = base.sourceOn
                } else {
                    failedSearches = 0
                }
            }
        }
        val untouched = untouched(tr)
        if (untouched && todo.isEmpty() && job == null) fromTable(tr, now, obj)
        held = untouched && todo.isNotEmpty()
        if (held) shift(clickTick(tr) - todo[0].tick)
        val tNow = tr.now(now)
        val gone = todo.filter { it.tick + (windowOf[it]?.last ?: 0) + 6 < tNow }
        if (gone.isNotEmpty()) {
            todo.removeAll(gone.toSet())
            dirty = true
        }
        if (solveAt == WaterSim.NONE && (todo.isNotEmpty() || tr.head.sourceOn || arr.isNotEmpty())) dirty = true
        if (failedSearches >= 2) dirty = false
        if (tr.head.closed == 0 && !tr.head.moving()) {
            todo.clear()
            return
        }
        if (job == null && (dirty || (failedSearches < 2 && !(held && solveAt != WaterSim.NONE) && now - lastPlanMs > 3000))) {
            val refresh = !dirty && solveAt != WaterSim.NONE
            val budget = if (untouched) 2500L else if (solveAt == WaterSim.NONE) 1000L else 350L
            val leadTicks = maxOf(
                WaterBoardTracker.AHEAD,
                ceil(DungeonPuzzles.waterReactionMs.value / 50.0 + latencyTicks()).toInt(),
            )
            val ahead = WaterReplan.ahead(leadTicks, budget, untouched)
            val target = tNow + ahead
            val committed = if (untouched) emptyList() else todo.filter { it.tick <= target }
            val base = tr.head.copy()
            val bits = HashMap<Int, Int>()
            for (fl in committed) if (fl.tick > base.time) bits.merge(fl.tick, 1 shl fl.lever) { a, b -> a xor b }
            while (base.time < target) base.step(bits[base.time + 1] ?: 0)
            val rest = if (untouched) todo else todo.filter { it.tick > target }
            val seeds = if (untouched) {
                listOf(startingAt(rest, base.time + 1))
            } else {
                listOf(rest, rest.map { WaterFlip(maxOf(it.tick, target + 1), it.lever) })
            }
            jobCommitted = committed
            jobUntouched = untouched
            jobArrivals = arr.size
            jobBase = base
            dirty = false
            lastPlanMs = now
            val first = if (untouched) {
                null
            } else {
                Minecraft.getInstance().player?.let { pl ->
                    val bp = pl.blockPosition()
                    val r = frame.relative(RoomPos(bp.x, bp.y, bp.z))
                    IntArray(7) { lv -> maxOf(0, spacing.from(r.x + 0.5, r.z + 0.5, lv) - ahead) }
                }
            }
            planFor = obj
            val kept = if (untouched) seeds[0] else rest
            job = coordinator.submit<Planned> {
                val p = planner.plan(
                    base, seeds, budget, Random.Default, first,
                    threads = if (refresh) 1 else WaterBoardPlanner.THREADS,
                    objective = obj,
                    iterations = WaterBoardPlanner.iterations(budget, obj),
                )
                Planned(p, kept, if (kept.isEmpty()) null else planner.score(base, kept, objective = obj))
            }
        }
    }

    private fun adopt(planned: Planned, base: WaterSim) {
        val p = planned.plan
        val committed = jobCommitted.filter { c -> todo.any { it == c } }
        val rest = if (jobUntouched) startingAt(todo, base.time + 1) else todo.filter { it.tick > base.time }
        val obj = planFor ?: WaterObjective.FASTEST
        val old = if (rest.isEmpty()) null else if (rest == planned.rest) planned.old else planner.score(base, rest, objective = obj)
        val pick = if (WaterReplan.keep(old)) old!! else p
        todo = (committed + pick.flips).sortedBy { it.tick }.toMutableList()
        solveAt = pick.solvedAt
        windowOf = committed.associateWith { -2..2 } + pick.flips.zip(pick.window).toMap()
    }

    private fun readBoard(level: ClientLevel, frame: RoomFrame): Pair<WaterBoardGeometry, WaterSim>? {
        fun st(x: Int, y: Int, z: Int) = level.getBlockState(toWorld(frame, intArrayOf(x, y, z)))
        val rows = ArrayList<String>()
        for (y in WaterBoardGeometry.BY1 downTo WaterBoardGeometry.BY0) {
            val sb = StringBuilder()
            for (x in WaterBoardGeometry.BX0..WaterBoardGeometry.BX1) {
                val a = st(x, y, 26)
                val b = st(x, y, 27)
                val pist = st(x, y, 28).`is`(Blocks.STICKY_PISTON)
                if (pist && (a.`is`(Blocks.MOVING_PISTON) || b.`is`(Blocks.MOVING_PISTON))) return null
                val ta = slotChar(a.block)
                val tb = slotChar(b.block)
                sb.append(when {
                    pist && ta != null -> ta
                    pist && tb != null && (a.isAir || a.`is`(Blocks.WATER)) -> tb.lowercaseChar()
                    a.isAir || a.`is`(Blocks.WATER) -> '.'
                    else -> '#'
                })
            }
            rows += sb.toString()
        }
        if (rows.sumOf { r -> r.count { it.uppercaseChar() in WaterBoardGeometry.SLOT_CHARS } } < 10) return null
        layout = WaterBoardPlanTable.layoutOf(rows)
        val (g, inn) = WaterBoardGeometry.parse(rows, frame.rotation.name)
        val water = IntArray(g.w * g.h) { -1 }
        for (c in water.indices) {
            val x = g.x(c)
            val y = g.y(c)
            if (x !in WaterBoardGeometry.BX0..WaterBoardGeometry.BX1 || y !in WaterBoardGeometry.BY0..82) continue
            val s = st(x, y, 26)
            if (s.`is`(Blocks.WATER)) water[c] = s.getValue(LiquidBlock.LEVEL)
        }
        val closed = readGates(level, frame) ?: return null
        val src = water[g.source] >= 0
        val sim = if (water.none { it >= 0 }) {
            WaterSim.fresh(g, inn, closed)
        } else {
            var wet = 0
            for (o in g.outletCell.indices) if (water[g.outletCell[o]] >= 0) wet = wet or (1 shl o)
            WaterSim.observed(g, inn, closed, water, src, wet, 0)
        }
        return g to sim
    }

    private fun slotChar(b: Block): Char? = when (b) {
        Blocks.QUARTZ_BLOCK -> 'Q'
        Blocks.GOLD_BLOCK -> 'G'
        Blocks.COAL_BLOCK -> 'C'
        Blocks.DIAMOND_BLOCK -> 'D'
        Blocks.EMERALD_BLOCK -> 'E'
        Blocks.TERRACOTTA -> 'T'
        else -> null
    }

    private fun readGates(level: ClientLevel, frame: RoomFrame): Int? {
        var c = 0
        for (o in WaterBoardGeometry.GATE_Z.indices) {
            val pos = toWorld(frame, intArrayOf(15, 56, WaterBoardGeometry.GATE_Z[o]))
            if (!level.hasChunk(pos.x shr 4, pos.z shr 4)) return null
            if (!level.getBlockState(pos).isAir) {
                c = c or (1 shl o)
            }
        }
        return c
    }

    private fun toWorld(frame: RoomFrame, r: IntArray): BlockPos =
        frame.real(RoomPos(r[0], r[1], r[2])).let { BlockPos(it.x, it.y, it.z) }

    private fun cellIndex(x: Int, y: Int): Int =
        (y - WaterBoardGeometry.Y0) * (WaterBoardGeometry.X1 - WaterBoardGeometry.X0 + 1) + (x - WaterBoardGeometry.X0)

    private fun leverByIndex(index: Int): Lever? = when (index) {
        0 -> Lever.QUARTZ
        1 -> Lever.GOLD
        2 -> Lever.COAL
        3 -> Lever.DIAMOND
        4 -> Lever.EMERALD
        5 -> Lever.CLAY
        6 -> Lever.WATER
        else -> null
    }
}
