package com.dellonpav.photopavi

// DAN: SUBSTITUA o conteúdo do seu DataModels.kt por este. Esta é a definição correta.
data class GpsPoint(val latitude: Double, val longitude: Double, val accuracy: Float = 0f, val altitude: Double = 0.0)
data class RoadPoint(val point: GpsPoint, val kilometer: Double, val name: String)
data class Dossier(val name: String, val roadData: List<RoadPoint>)

