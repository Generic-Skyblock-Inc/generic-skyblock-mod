package dev.gsm.core.data

import org.slf4j.LoggerFactory
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

enum class AvgBinWindow(val label: String, val hours: Int) {
    ONE_DAY("1d", 24),
    THREE_DAYS("3d", 72),
    SEVEN_DAYS("7d", 168),
}

class BinHistory(private val capacityHours: Int = AvgBinWindow.SEVEN_DAYS.hours) {
    private class Bucket(val hour: Long, var means: FloatArray, var counts: ByteArray)

    private val ids = ArrayList<String>()
    private val indexes = HashMap<String, Int>()
    private val buckets = ArrayDeque<Bucket>()

    @Volatile
    var version: Long = 0
        private set

    @Synchronized
    fun record(epochMs: Long, prices: Map<String, Double>) {
        val hour = Math.floorDiv(epochMs, MS_PER_HOUR)
        val last = buckets.lastOrNull()
        if (last != null && hour < last.hour) return
        val bucket = if (last?.hour == hour) last else Bucket(hour, FloatArray(ids.size), ByteArray(ids.size)).also(buckets::addLast)
        for ((id, price) in prices) {
            val sample = price.toFloat()
            if (!sample.isFinite() || sample <= 0f) continue
            val index = indexes.getOrPut(id) { ids.add(id); ids.size - 1 }
            ensureCapacity(bucket, index + 1)
            val count = bucket.counts[index].toInt()
            if (count >= Byte.MAX_VALUE) continue
            bucket.means[index] = if (count == 0) sample
            else ((bucket.means[index].toDouble() * count + price) / (count + 1)).toFloat()
            bucket.counts[index] = (count + 1).toByte()
        }
        while (buckets.isNotEmpty() && buckets.first().hour <= hour - capacityHours) buckets.removeFirst()
        version++
    }

    @Synchronized
    fun average(id: String, window: AvgBinWindow, nowMs: Long): Double? {
        val index = indexes[id] ?: return null
        val hour = Math.floorDiv(nowMs, MS_PER_HOUR)
        val hours = (hour - window.hours + 1)..hour
        var sum = 0.0
        var samples = 0
        for (bucket in buckets) {
            if (bucket.hour !in hours || index >= bucket.counts.size) continue
            val count = bucket.counts[index].toInt()
            sum += bucket.means[index].toDouble() * count
            samples += count
        }
        return if (samples == 0) null else sum / samples
    }

    @Synchronized
    fun averages(window: AvgBinWindow, nowMs: Long): Map<String, Double> {
        val hour = Math.floorDiv(nowMs, MS_PER_HOUR)
        val hours = (hour - window.hours + 1)..hour
        val sums = DoubleArray(ids.size)
        val samples = IntArray(ids.size)
        for (bucket in buckets) {
            if (bucket.hour !in hours) continue
            for (index in bucket.counts.indices) {
                val count = bucket.counts[index].toInt()
                sums[index] += bucket.means[index].toDouble() * count
                samples[index] += count
            }
        }
        return buildMap {
            for (index in ids.indices) if (samples[index] > 0) put(ids[index], sums[index] / samples[index])
        }
    }

    fun write(output: OutputStream) {
        val raw = synchronized(this) { encode() }
        GZIPOutputStream(output).use { it.write(raw) }
    }

    private fun encode(): ByteArray {
        val used = ids.indices.filter { index -> buckets.any { index < it.counts.size && it.counts[index] > 0 } }
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use { data ->
            data.writeInt(FORMAT_VERSION)
            data.writeInt(used.size)
            used.forEach { data.writeUTF(ids[it]) }
            data.writeInt(buckets.size)
            for (bucket in buckets) {
                data.writeLong(bucket.hour)
                for (index in used) {
                    val present = index < bucket.counts.size
                    data.writeByte(if (present) bucket.counts[index].toInt() else 0)
                    data.writeFloat(if (present) bucket.means[index] else 0f)
                }
            }
        }
        return bytes.toByteArray()
    }

    fun read(input: InputStream) {
        DataInputStream(GZIPInputStream(input)).use { data ->
            val format = data.readInt()
            if (format != FORMAT_VERSION) throw IOException("Unknown bin history format $format")
            val idCount = data.readInt()
            if (idCount !in 0..MAX_IDS) throw IOException("Bad bin history id count $idCount")
            val readIds = List(idCount) { data.readUTF() }
            if (readIds.toSet().size != idCount) throw IOException("Duplicate bin history IDs")
            val bucketCount = data.readInt()
            if (bucketCount !in 0..capacityHours) throw IOException("Bad bin history bucket count $bucketCount")
            val readBuckets = List(bucketCount) {
                val hour = data.readLong()
                val counts = ByteArray(idCount)
                val means = FloatArray(idCount)
                for (index in 0 until idCount) {
                    val count = data.readByte()
                    val mean = data.readFloat()
                    if (count < 0) throw IOException("Invalid bin history sample count")
                    if (count > 0 && (!mean.isFinite() || mean <= 0f)) throw IOException("Invalid bin history price")
                    counts[index] = count
                    if (count > 0) means[index] = mean
                }
                Bucket(hour, means, counts)
            }
            if (readBuckets.zipWithNext().any { (a, b) -> a.hour >= b.hour }) throw IOException("Unordered bin history")
            if (data.read() != -1) throw IOException("Trailing bin history data")
            replace(readIds, readBuckets)
        }
    }

    @Synchronized
    private fun replace(newIds: List<String>, newBuckets: List<Bucket>) {
        ids.clear()
        indexes.clear()
        newIds.forEachIndexed { index, id ->
            ids += id
            indexes[id] = index
        }
        buckets.clear()
        buckets.addAll(newBuckets)
        version++
    }

    private fun ensureCapacity(bucket: Bucket, size: Int) {
        if (bucket.counts.size >= size) return
        val grown = maxOf(size, ids.size)
        bucket.means = bucket.means.copyOf(grown)
        bucket.counts = bucket.counts.copyOf(grown)
    }

    private companion object {
        const val MS_PER_HOUR = 3_600_000L
        const val FORMAT_VERSION = 1
        const val MAX_IDS = 200_000
    }
}

class BinHistoryStore(path: () -> Path, val history: BinHistory = BinHistory()) {
    private val logger = LoggerFactory.getLogger(BinHistoryStore::class.java)
    private val cacheFile by lazy(path)
    private var loaded = false

    @Synchronized
    fun record(epochMs: Long, prices: Map<String, Double>) {
        loadIfNeeded()
        if (!loaded) return
        history.record(epochMs, prices)
        try {
            writeAtomic(cacheFile)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not save {}", cacheFile.fileName, error)
        }
    }

    @Synchronized
    internal fun loadIfNeeded() {
        if (loaded) return
        val file = try {
            cacheFile
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Could not resolve bin history cache", error)
            return
        }
        load(file)
        loaded = true
    }

    private fun load(file: Path) {
        if (Files.notExists(file)) return
        try {
            Files.newInputStream(file).use(history::read)
        } catch (error: Exception) {
            if (error !is IOException && error !is SecurityException) throw error
            logger.warn("Ignoring unreadable {}", file.fileName, error)
        }
    }

    private fun writeAtomic(file: Path) {
        val directory = file.toAbsolutePath().parent
        Files.createDirectories(directory)
        val temp = Files.createTempFile(directory, "gsm-bin-history-", ".tmp")
        try {
            Files.newOutputStream(temp).use(history::write)
            try {
                Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
            } catch (_: AtomicMoveNotSupportedException) {
                Files.move(temp, file, REPLACE_EXISTING)
            }
        } finally {
            Files.deleteIfExists(temp)
        }
    }
}
