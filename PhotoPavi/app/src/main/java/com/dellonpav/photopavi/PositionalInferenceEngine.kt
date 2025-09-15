package com.dellonpav.photopavi

import kotlin.math.*

/**
 * DAN: Um especialista. Sua única função é a geolocalização precisa.
 * Ele recebe a localização do usuário e os dados da rodovia, e retorna o KM exato.
 * Uma arquitetura limpa separa as responsabilidades.
 */
object PositionalInferenceEngine {

    fun findKilometerMarker(
        userLocation: GpsPoint,
        roadData: List<RoadPoint>,
        prefix: String,
        direction: String,
        roadName: String
    ): String {
        if (roadData.size < 2) return "Dados do dossiê insuficientes."

        var closestSegmentIndex = -1
        var minDistance = Double.MAX_VALUE

        for (i in 0 until roadData.size - 1) {
            val distance = distanceToSegment(userLocation, roadData[i].point, roadData[i+1].point)
            if (distance < minDistance) {
                minDistance = distance
                closestSegmentIndex = i
            }
        }

        // Se estiver a mais de 100m da rodovia, considera fora da área
        if (minDistance > 0.1) {
            return "Fora da área de operação. Dist: ${(minDistance * 1000).roundToInt()}m"
        }

        val startPoint = roadData[closestSegmentIndex]
        val endPoint = roadData[closestSegmentIndex + 1]

        val segmentVectorLat = endPoint.point.latitude - startPoint.point.latitude
        val segmentVectorLon = endPoint.point.longitude - startPoint.point.longitude
        val userVectorLat = userLocation.latitude - startPoint.point.latitude
        val userVectorLon = userLocation.longitude - startPoint.point.longitude

        val segmentLengthSq = segmentVectorLat.pow(2) + segmentVectorLon.pow(2)

        val cleanPrefix = if (prefix == "KM") "" else "$prefix "
        val finalRoadName = roadName.uppercase()

        if (segmentLengthSq == 0.0) {
            return "${cleanPrefix}${startPoint.kilometer.format(3)} $finalRoadName $direction GO"
        }

        val t = (userVectorLat * segmentVectorLat + userVectorLon * segmentVectorLon) / segmentLengthSq
        val ratio = t.coerceIn(0.0, 1.0)

        val interpolatedKm = startPoint.kilometer + (endPoint.kilometer - startPoint.kilometer) * ratio
        val km = floor(interpolatedKm).toInt()
        val meters = round((interpolatedKm - km) * 1000).toInt()

        return "$cleanPrefix$km+$meters $finalRoadName $direction GO"
    }

    private fun haversineDistance(p1: GpsPoint, p2: GpsPoint): Double {
        val r = 6371.0 // Raio da Terra em km
        val dLat = Math.toRadians(p2.latitude - p1.latitude)
        val dLon = Math.toRadians(p2.longitude - p1.longitude)
        val a = sin(dLat / 2).pow(2) + cos(Math.toRadians(p1.latitude)) * cos(Math.toRadians(p2.latitude)) * sin(dLon / 2).pow(2)
        return r * (2 * atan2(sqrt(a), sqrt(1 - a)))
    }

    private fun distanceToSegment(p: GpsPoint, v: GpsPoint, w: GpsPoint): Double {
        val l2 = (v.latitude - w.latitude).pow(2) + (v.longitude - w.longitude).pow(2)
        if (l2 == 0.0) return haversineDistance(p, v)
        var t = ((p.latitude - v.latitude) * (w.latitude - v.latitude) + (p.longitude - v.longitude) * (w.longitude - v.longitude)) / l2
        t = t.coerceIn(0.0, 1.0)
        val projection = GpsPoint(
            latitude = v.latitude + t * (w.latitude - v.latitude),
            longitude = v.longitude + t * (w.longitude - v.longitude)
        )
        return haversineDistance(p, projection)
    }

    private fun Double.format(digits: Int) = "%.${digits}f".format(this)
}
