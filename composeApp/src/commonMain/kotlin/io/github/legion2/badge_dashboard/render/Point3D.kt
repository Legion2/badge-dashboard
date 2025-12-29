package io.github.legion2.badge_dashboard.render

import kotlin.math.cos
import kotlin.math.sin

import kotlin.math.PI

fun toRadians(deg: Double): Double = deg / 180.0 * PI

fun toDegrees(rad: Double): Double = rad * 180.0 / PI

data class Point3D(
    val x: Double,
    val y: Double,
    val z: Double
) {
    fun rotateX(angle: Double): Point3D {
        val rad = toRadians(angle)
        val cos = cos(rad)
        val sin = sin(rad)
        return Point3D(
            x,
            y * cos - z * sin,
            y * sin + z * cos
        )
    }

    fun rotateY(angle: Double): Point3D {
        val rad = toRadians(angle)
        val cos = cos(rad)
        val sin = sin(rad)
        return Point3D(
            x * cos + z * sin,
            y,
            -x * sin + z * cos
        )
    }

    fun rotateZ(angle: Double): Point3D {
        val rad = toRadians(angle)
        val cos = cos(rad)
        val sin = sin(rad)
        return Point3D(
            x * cos - y * sin,
            x * sin + y * cos,
            z
        )
    }

    fun add(other: Point3D): Point3D {
        return Point3D(x + other.x, y + other.y, z + other.z)
    }

    fun subtract(other: Point3D): Point3D {
        return Point3D(x - other.x, y - other.y, z - other.z)
    }

    fun crossProduct(other: Point3D): Point3D {
        return Point3D(
            y * other.z - z * other.y,
            z * other.x - x * other.z,
            x * other.y - y * other.x
        )
    }

    fun dotProduct(other: Point3D): Double {
        return x * other.x + y * other.y + z * other.z
    }
} 