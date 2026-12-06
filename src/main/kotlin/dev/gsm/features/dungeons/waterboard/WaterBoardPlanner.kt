package dev.gsm.features.dungeons.waterboard

import java.util.concurrent.Executors
import java.util.concurrent.Future
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.pow
import kotlin.random.Random

internal data class WaterFlip(val tick: Int, val lever: Int)

internal class WaterPlan(
    val flips: List<WaterFlip>,
    val solvedAt: Int,
    val cost: Double,
    val window: List<IntRange> = emptyList(),
) {
    val solved get() = solvedAt != WaterSim.NONE

    override fun toString() =
        "WaterPlan(${flips.joinToString { "${WaterBoardGeometry.LEVERS[it.lever]}@${it.tick}" }} -> ${if (solved) solvedAt else "unsolved"})"
}

internal object WaterReplan {
    fun ahead(leadTicks: Int, budgetMs: Long, untouched: Boolean): Int =
        leadTicks + if (untouched) 0 else ceil(budgetMs / 50.0).toInt()

    fun keep(old: WaterPlan?): Boolean = old != null && old.solved
}

internal enum class WaterObjective(val label: String) {
    FASTEST("fastest"),
    SAFEST("safest"),
    EASIEST("easiest"),
    BALANCED("balanced"),
    ;

    val trials: Boolean get() = this == SAFEST || this == BALANCED

    companion object {
        val labels: List<String> = entries.map(WaterObjective::label)
        fun of(label: String): WaterObjective = entries.firstOrNull { it.label.equals(label, ignoreCase = true) } ?: SAFEST
    }
}

internal class WaterBoardPlanner(private val spacing: Spacing = Spacing(), private val hold: Int = HOLD) {
    class Spacing(val minGap: Int = 4, val reach: Double = 4.5, val blocksPerTick: Double = 0.28) {
        private val table = Array(7) { a -> IntArray(7) { b -> gap(a, b) } }

        private fun gap(a: Int, b: Int): Int {
            val pa = WaterBoardGeometry.LEVER_POS[a]
            val pb = WaterBoardGeometry.LEVER_POS[b]
            val d = hypot((pa[0] - pb[0]).toDouble(), (pa[2] - pb[2]).toDouble())
            val walk = max(0.0, d - 2 * reach)
            return max(minGap, minGap + ceil(walk / blocksPerTick).toInt())
        }

        fun between(a: Int, b: Int) = table[a][b]

        fun from(x: Double, z: Double, lever: Int): Int {
            val p = WaterBoardGeometry.LEVER_POS[lever]
            val walk = max(0.0, hypot(p[0] + 0.5 - x, p[2] + 0.5 - z) - 4.0)
            return 2 + ceil(walk / blocksPerTick).toInt()
        }
    }

    fun plan(
        base: WaterSim,
        seeds: List<List<WaterFlip>>,
        budgetMs: Long,
        rnd: Random = Random.Default,
        first: IntArray? = null,
        horizon: Int = 700,
        threads: Int = THREADS,
        objective: WaterObjective = WaterObjective.FASTEST,
        trials: Int = LIVE_TRIALS,
        iterations: Int = Int.MAX_VALUE,
    ): WaterPlan {
        val t0 = base.time + 1
        val levers = base.geo.slotLever.distinct().sorted().toIntArray()
        val starts = (seeds.map { normalize(it, t0) } + listOf(emptyList())).distinct()
        val budgetNs = budgetMs * 1_000_000
        val seedsRnd = LongArray(threads) { rnd.nextLong() }
        fun ev() = Evaluator(base, t0, horizon, spacing, first, hold, objective, trials)
        val runs = if (threads <= 1) {
            listOf(anneal(ev(), starts, budgetNs, iterations, WaterXorwow(seedsRnd[0]), levers))
        } else {
            joinAll((0 until threads).map { k ->
                pool.submit<List<Pair<List<WaterFlip>, Double>>> {
                    anneal(ev(), starts, budgetNs, iterations, WaterXorwow(seedsRnd[k]), levers)
                }
            })
        }
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        val eval = ev()
        val pick = if (!objective.trials) {
            runs.flatten().minByOrNull { it.second }!!.first
        } else {
            fun check() = Evaluator(
                base, t0, horizon, spacing, first, hold, objective,
                if (trials >= TABLE_TRIALS) TABLE_CHECK else LIVE_CHECK, seedBase = 0x0c4ec4L,
            )
            val cands = (starts + runs.flatten().map { it.first }).distinct()
            fun cheapest(k: Int, step: Int): Pair<Int, Double> {
                val c = check()
                var at = -1
                var low = Double.POSITIVE_INFINITY
                for (i in k until cands.size step step) {
                    if (Thread.currentThread().isInterrupted) break
                    val v = c.cost(cands[i], low)
                    if (v < low) {
                        low = v
                        at = i
                    }
                }
                return at to low
            }
            val found = if (threads <= 1) {
                listOf(cheapest(0, 1))
            } else {
                joinAll((0 until threads).map { k -> pool.submit<Pair<Int, Double>> { cheapest(k, threads) } })
            }
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            cands[found.filter { it.first >= 0 }.minWith(compareBy({ it.second }, { it.first })).first]
        }
        val flips = polish(eval, pick)
        val solved = eval.solvedAt(flips)
        return WaterPlan(flips, solved, eval.cost(flips), if (solved != WaterSim.NONE) windows(eval, flips, solved) else emptyList())
    }

    private fun anneal(
        eval: Evaluator,
        starts: List<List<WaterFlip>>,
        budgetNs: Long,
        iterations: Int,
        rnd: WaterXorwow,
        levers: IntArray,
    ): List<Pair<List<WaterFlip>, Double>> {
        val begin = System.nanoTime()
        var best: Pair<List<WaterFlip>, Double>? = null
        val top = ArrayList<Pair<List<WaterFlip>, Double>>()
        fun keep(f: List<WaterFlip>, c: Double) {
            if (top.size >= KEEP && c >= top.last().second) return
            if (top.any { it.first == f }) return
            var i = top.size
            while (i > 0 && top[i - 1].second > c) i--
            top.add(i, f to c)
            if (top.size > KEEP) top.removeAt(top.size - 1)
        }
        for (s in starts) {
            val c = eval.cost(s)
            keep(s, c)
            if (best == null || c < best.second) best = s to c
        }
        var cur = best!!.first
        var curCost = best.second
        var iter = 0
        val temp0 = 60.0
        val temp1 = 0.5
        while (true) {
            val el = System.nanoTime() - begin
            if (el >= budgetNs || iter >= iterations || Thread.currentThread().isInterrupted) break
            iter++
            val temp = temp0 * (temp1 / temp0).pow(max(el.toDouble() / budgetNs, iter.toDouble() / iterations))
            val cand = mutate(cur, eval.t0, rnd, levers)
            rnd.mark()
            val u = rnd.nextDouble()
            val c = eval.cost(cand, refusedFrom(curCost, u, temp))
            if (c < curCost) rnd.reset()
            if (c < curCost || u < exp((curCost - c) / temp)) {
                cur = cand
                curCost = c
                keep(cand, c)
                if (c < best!!.second) best = cand to c
            }
            if (iter % 400 == 0 && curCost > best!!.second + 30) {
                cur = best.first
                curCost = best.second
            }
        }
        return top
    }

    private fun refusedFrom(curCost: Double, u: Double, temp: Double): Double {
        fun refused(c: Double) = c >= curCost && !(u < exp((curCost - c) / temp))
        var b = curCost - temp * ln(u)
        if (b.isNaN() || b == Double.POSITIVE_INFINITY) return Double.POSITIVE_INFINITY
        b += abs(b) * 1e-9 + 1e-6
        var n = 0
        while (!refused(b)) {
            if (++n > 8) return Double.POSITIVE_INFINITY
            b += max(1.0, abs(b) * 1e-6)
        }
        return b
    }

    private fun polish(eval: Evaluator, start: List<WaterFlip>): List<WaterFlip> {
        var cur = start
        var c = eval.cost(cur)
        var changed = true
        while (changed) {
            changed = false
            for (i in cur.indices.reversed()) {
                if (i >= cur.size) continue
                val t = cur.toMutableList().also { it.removeAt(i) }
                val tc = eval.cost(t, Math.nextUp(c))
                if (tc <= c) {
                    cur = t
                    c = tc
                    changed = true
                }
            }
            loop@ for (i in cur.indices) {
                for (j in i + 1 until cur.size) {
                    if (cur[i].lever != cur[j].lever) continue
                    val t = cur.filterIndexed { k, _ -> k != i && k != j }
                    val tc = eval.cost(t, Math.nextUp(c))
                    if (tc <= c) {
                        cur = t
                        c = tc
                        changed = true
                        break@loop
                    }
                }
            }
            for (i in cur.indices) {
                for (d in intArrayOf(-2, -1, 1, 2)) {
                    val tick = cur[i].tick + d
                    if (tick < eval.t0) continue
                    val t = cur.toMutableList().also { it[i] = WaterFlip(tick, cur[i].lever) }.sortedBy { it.tick }
                    val tc = eval.cost(t, c)
                    if (tc < c) {
                        cur = t
                        c = tc
                        changed = true
                    }
                }
            }
        }
        return cur
    }

    fun score(
        base: WaterSim,
        flips: List<WaterFlip>,
        first: IntArray? = null,
        horizon: Int = 700,
        objective: WaterObjective = WaterObjective.FASTEST,
        trials: Int = LIVE_TRIALS,
    ): WaterPlan {
        val t0 = base.time + 1
        val eval = Evaluator(base, t0, horizon, spacing, first, hold, objective, trials)
        val f = normalize(flips, t0)
        val solved = eval.solvedAt(f)
        return WaterPlan(f, solved, eval.cost(f), if (solved != WaterSim.NONE) windows(eval, f, solved) else emptyList())
    }

    private fun windows(eval: Evaluator, flips: List<WaterFlip>, solved: Int): List<IntRange> = flips.indices.map { i ->
        fun ok(d: Int): Boolean {
            val t = flips[i].tick + d
            if (t < eval.t0) return false
            val moved = flips.toMutableList().also { it[i] = WaterFlip(t, flips[i].lever) }.sortedBy { it.tick }
            return eval.solvesCleanlyBy(moved, solved + SLACK)
        }
        var lo = 0
        while (lo > -WINDOW_PROBE && ok(lo - 1)) lo--
        var hi = 0
        while (hi < WINDOW_PROBE && ok(hi + 1)) hi++
        lo..hi
    }

    private fun normalize(f: List<WaterFlip>, t0: Int): List<WaterFlip> =
        f.map { if (it.tick < t0) WaterFlip(t0, it.lever) else it }.sortedBy { it.tick }

    private fun mutate(p: List<WaterFlip>, t0: Int, rnd: Random, levers: IntArray): List<WaterFlip> {
        val f = p.toMutableList()
        val last = f.maxOfOrNull { it.tick } ?: t0
        fun lever() = if (rnd.nextInt(8) == 0) WaterSim.WATER_LEVER else levers[rnd.nextInt(levers.size)]
        when (if (f.isEmpty()) 0 else rnd.nextInt(12)) {
            0, 1 -> f += WaterFlip(t0 + rnd.nextInt(max(80, last - t0 + 80)), lever())
            2 -> f.removeAt(rnd.nextInt(f.size))
            3 -> {
                val i = rnd.nextInt(f.size)
                f[i] = WaterFlip(f[i].tick, lever())
            }
            4 -> {
                val lv = lever()
                val t = t0 + rnd.nextInt(max(80, last - t0 + 60))
                f += WaterFlip(t, lv)
                f += WaterFlip(t + 10 + rnd.nextInt(120), lv)
            }
            5, 6 -> {
                val i = rnd.nextInt(f.size)
                val d = if (rnd.nextBoolean()) rnd.nextInt(-12, 13) else rnd.nextInt(-3, 4)
                val from = f.sortedBy { it.tick }[i].tick
                for (k in f.indices) if (f[k].tick >= from) f[k] = WaterFlip(max(t0, f[k].tick + d), f[k].lever)
            }
            else -> {
                val i = rnd.nextInt(f.size)
                val d = if (rnd.nextInt(4) == 0) rnd.nextInt(-40, 41) else rnd.nextInt(-6, 7)
                f[i] = WaterFlip(max(t0, f[i].tick + d), f[i].lever)
            }
        }
        return f.sortedBy { it.tick }
    }

    private class Evaluator(
        val base: WaterSim,
        val t0: Int,
        val horizon: Int,
        val spacing: Spacing,
        val first: IntArray?,
        val hold: Int,
        val objective: WaterObjective = WaterObjective.FASTEST,
        val trials: Int = LIVE_TRIALS,
        seedBase: Long = 0x5eed_0000L,
    ) {
        private val sim = base.copy()
        var wrongs = 0
            private set
        private val seeds = LongArray(trials) { seedBase + 7919L * it }
        private val rng = WaterLcg()
        private var ticks = IntArray(16)
        private var levers = IntArray(16)
        private var n = 0

        private var deadline = Int.MAX_VALUE
        private var clean = false
        private var bound = Double.POSITIVE_INFINITY
        private var cut = false
        private var partial = 0.0
        private var flipCost = 0.0
        private var effortCost = 0.0
        private var feasCost = 0.0

        fun solvedAt(f: List<WaterFlip>): Int {
            run(f)
            return sim.solvedAt
        }

        fun solvesCleanlyBy(f: List<WaterFlip>, by: Int): Boolean {
            deadline = by
            clean = true
            run(f)
            deadline = Int.MAX_VALUE
            clean = false
            return !cut && sim.solvedAt != WaterSim.NONE && sim.solvedAt <= by && wrongs == 0
        }

        private fun run(f: List<WaterFlip>) {
            n = 0
            for (fl in f) add(fl.tick, fl.lever)
            run(null)
        }

        private fun jittered(f: List<WaterFlip>) {
            n = 0
            for (fl in f) add(max(t0, fl.tick + rng.nextInt(2 * JITTER + 1) - JITTER), fl.lever)
        }

        private fun add(tick: Int, lever: Int) {
            if (n == ticks.size) {
                ticks = ticks.copyOf(2 * n)
                levers = levers.copyOf(2 * n)
            }
            var j = n++
            while (j > 0 && ticks[j - 1] > tick) {
                ticks[j] = ticks[j - 1]
                levers[j] = levers[j - 1]
                j--
            }
            ticks[j] = tick
            levers[j] = lever
        }

        private fun run(rng: WaterLcg?) {
            sim.setFrom(base)
            sim.rng = rng
            sim.randomRate = if (rng != null) RANDOM_RATE else 0.0
            sim.hold = hold
            sim.solvedAt = WaterSim.NONE
            cut = false
            val cutting = clean || deadline != Int.MAX_VALUE || bound != Double.POSITIVE_INFINITY
            val wrong0 = base.wrongHits
            var i = 0
            val end = t0 + horizon
            while (sim.time < end) {
                var bits = 0
                while (i < n && ticks[i] == sim.time + 1) {
                    bits = bits xor (1 shl levers[i])
                    i++
                }
                sim.step(bits)
                if (sim.solvedAt != WaterSim.NONE) break
                if (i >= n && !sim.moving()) {
                    if (sim.closed == 0) sim.solvedAt = sim.openSince
                    break
                }
                if (!cutting) continue
                val soonest = if (sim.closed == 0) sim.openSince else sim.time + 1
                val w = sim.wrongHits - wrong0
                if (soonest > deadline || (clean && w > 0) ||
                    (bound != Double.POSITIVE_INFINITY && total(over(max(0, soonest - t0) + 15.0 * w)) >= bound)
                ) {
                    cut = true
                    break
                }
            }
            sim.rng = null
            wrongs = sim.wrongHits - wrong0
        }

        private fun over(x: Double): Double = if (objective.trials) (partial + x) / trials else x

        private fun total(x: Double): Double = when (objective) {
            WaterObjective.FASTEST, WaterObjective.SAFEST -> x + flipCost
            WaterObjective.EASIEST -> x + flipCost + effortCost
            WaterObjective.BALANCED -> x + 0.5 * (flipCost + effortCost)
        } + feasCost

        private fun outcome(): Double =
            if (sim.solvedAt != WaterSim.NONE) max(0, sim.solvedAt - t0).toDouble()
            else 10_000.0 + 1_000.0 * Integer.bitCount(sim.closed)

        private fun feasibility(f: List<WaterFlip>): Double {
            var c = 0.0
            for (k in f.indices) {
                if (k == 0) {
                    first?.let {
                        val need = t0 + it[f[0].lever]
                        if (f[0].tick < need) c += 20.0 * (need - f[0].tick)
                    }
                    continue
                }
                val need = spacing.between(f[k - 1].lever, f[k].lever)
                val gap = f[k].tick - f[k - 1].tick
                if (gap < need) c += 20.0 * (need - gap)
            }
            return c
        }

        private fun effort(f: List<WaterFlip>): Double {
            var c = 0.0
            for (k in 1 until f.size) {
                val need = spacing.between(f[k - 1].lever, f[k].lever)
                c += 0.5 * (need - spacing.minGap)
                val gap = f[k].tick - f[k - 1].tick
                if (gap < need + EASE_ROOM) c += 2.0 * (need + EASE_ROOM - gap)
            }
            return c
        }

        private fun trialsMean(f: List<WaterFlip>): Double {
            partial = 0.0
            for (k in 0 until trials) {
                rng.seed(seeds[k])
                jittered(f)
                run(rng)
                if (cut) return 0.0
                partial += outcome() + 15.0 * wrongs
                if (total(partial / trials) >= bound) {
                    cut = true
                    return 0.0
                }
            }
            return partial / trials
        }

        fun cost(f: List<WaterFlip>, refuse: Double = Double.POSITIVE_INFINITY): Double {
            flipCost = f.size * when (objective) {
                WaterObjective.FASTEST -> FASTEST_FLIP_COST
                WaterObjective.SAFEST -> SAFE_FLIP_COST
                else -> EASY_FLIP_COST
            }
            effortCost = if (objective == WaterObjective.EASIEST || objective == WaterObjective.BALANCED) effort(f) else 0.0
            feasCost = feasibility(f)
            bound = refuse
            val x = if (objective.trials) trialsMean(f) else {
                run(f)
                outcome() + 15.0 * wrongs
            }
            bound = Double.POSITIVE_INFINITY
            if (cut) return Double.POSITIVE_INFINITY
            var c = total(x)
            if (c >= refuse) return Double.POSITIVE_INFINITY
            if (objective.trials) run(f)
            if (sim.solvedAt != WaterSim.NONE) c += 5.0 * f.count { it.tick > sim.solvedAt }
            return c
        }
    }

    companion object {
        const val SLACK = 10
        const val WINDOW_PROBE = 20
        const val HOLD = 10
        const val FASTEST_FLIP_COST = 2.0
        const val SAFE_FLIP_COST = 6.0
        const val EASY_FLIP_COST = 40.0
        const val EASE_ROOM = 10
        const val RANDOM_RATE = 1.0 / 350
        const val JITTER = 2
        const val LIVE_TRIALS = 6
        const val TABLE_TRIALS = 24
        const val LIVE_CHECK = 40
        const val TABLE_CHECK = 400
        const val KEEP = 16
        const val RUN_RATE = 60
        const val TRIAL_RATE = 6

        fun iterations(budgetMs: Long, objective: WaterObjective): Int =
            (budgetMs * if (objective.trials) TRIAL_RATE else RUN_RATE).toInt()

        val THREADS = maxOf(1, minOf(2, Runtime.getRuntime().availableProcessors() - 2))

        private fun <T> joinAll(fs: List<Future<T>>): List<T> = try {
            fs.map { it.get() }
        } catch (e: InterruptedException) {
            fs.forEach { it.cancel(true) }
            throw e
        }

        private val pool = Executors.newFixedThreadPool(THREADS) { r ->
            Thread(r, "gsm-waterboard-planner").apply {
                isDaemon = true
                priority = Thread.MIN_PRIORITY
            }
        }
    }
}

internal class WaterXorwow(seed: Long) : Random() {
    private var x = seed.toInt()
    private var y = (seed shr 32).toInt()
    private var z = 0
    private var w = 0
    private var v = x.inv()
    private var addend = (x shl 10) xor (y ushr 4)
    private val saved = IntArray(6)

    init {
        repeat(64) { nextInt() }
    }

    override fun nextInt(): Int {
        var t = x
        t = t xor (t ushr 2)
        x = y
        y = z
        z = w
        val v0 = v
        w = v0
        t = (t xor (t shl 1)) xor v0 xor (v0 shl 4)
        v = t
        addend += 362437
        return t + addend
    }

    override fun nextBits(bitCount: Int): Int = nextInt().ushr(32 - bitCount) and (-bitCount).shr(31)

    fun mark() {
        saved[0] = x
        saved[1] = y
        saved[2] = z
        saved[3] = w
        saved[4] = v
        saved[5] = addend
    }

    fun reset() {
        x = saved[0]
        y = saved[1]
        z = saved[2]
        w = saved[3]
        v = saved[4]
        addend = saved[5]
    }
}
