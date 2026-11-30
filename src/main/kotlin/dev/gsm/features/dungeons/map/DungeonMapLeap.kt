package dev.gsm.features.dungeons.map

internal data class MapLeapMarker(val name: String, val x: Float, val y: Float)

internal object DungeonMapLeap {
    fun pick(markers: List<MapLeapMarker>, x: Float, y: Float, radius: Float): String? {
        val radiusSq = radius * radius
        return markers
            .map { it to distanceSq(it, x, y) }
            .filter { (_, distance) -> distance <= radiusSq }
            .minByOrNull { (_, distance) -> distance }
            ?.first?.name
    }

    private fun distanceSq(marker: MapLeapMarker, x: Float, y: Float): Float {
        val dx = marker.x - x
        val dy = marker.y - y
        return dx * dx + dy * dy
    }
}
