package com.euronav.app

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Ennél közelebb a valódi métert írjuk ki, mert már szinte látjuk egymást; távolabb a játék kilométerét. */
private const val NEAR_METERS = 1000.0

/** Merre van a másik pont: radián, északtól az óramutató járása szerint. */
fun directionTo(from: Pose, to: Pose): Double = atan2(to.x - from.x, from.z - to.z)

/** Légvonalbeli távolság. */
fun friendDistance(me: Telemetry, friend: Telemetry): String {
    val meters = hypot(friend.x - me.x, friend.z - me.z)
    return when {
        meters < 30 -> "melletted"
        meters < NEAR_METERS -> "${(meters / 10).roundToInt() * 10} m"
        else -> "${(meters * MAP_SCALE / 1000).roundToInt()} km"
    }
}

fun friendSpeed(friend: Telemetry): String = when {
    friend.paused -> "szünetel"
    abs(friend.speedKmh) < 1 -> "áll"
    else -> "${abs(friend.speedKmh).roundToInt()} km/h"
}

fun friendJob(friend: Telemetry): String =
    if (friend.destinationCity.isBlank()) {
        "Nincs fuvarja"
    } else {
        listOf(friend.cargo, "célja ${friend.destinationCity}").filter { it.isNotBlank() }.joinToString(" · ")
    }

/** Amíg a másik játékos nem ül kamionban, a helyzete nulla: ilyenkor nincs mit mutatni. */
fun hasPlace(t: Telemetry): Boolean = t.x != 0.0 || t.z != 0.0

/** Mennyit kell elmozdulnia, hogy újratervezzük hozzá az utat: közel gyakrabban, messziről ritkábban. */
fun friendMoved(goal: Destination, friend: Telemetry, me: Telemetry): Boolean =
    hypot(friend.x - goal.x, friend.z - goal.z) > maxOf(300.0, hypot(friend.x - me.x, friend.z - me.z) * 0.1)
