package dev.gsm.features.dungeons

internal class LeapHide {
    private var endsAt: Long? = null

    fun start(now: Long, seconds: Double) {
        endsAt = now + (seconds * 1000).toLong()
    }

    fun active(now: Long): Boolean {
        val end = endsAt ?: return false
        if (now < end) return true
        endsAt = null
        return false
    }

    fun hides(name: String, distanceSq: Double, team: Set<String>, now: Long): Boolean =
        active(now) && distanceSq <= RADIUS * RADIUS && name.lowercase() in team

    fun clear() {
        endsAt = null
    }

    private companion object {
        const val RADIUS = 1.5
    }
}
