package app.munshi.core

import java.io.File

/** The faster half of the processor's cores, or none when the phone does not say how fast they are. */
fun fastCores(cpus: File = File("/sys/devices/system/cpu")): List<Int> {
    val speeds = (0 until Runtime.getRuntime().availableProcessors()).associateWith { core ->
        try {
            File(cpus, "cpu$core/cpufreq/cpuinfo_max_freq").readText().trim().toLong()
        } catch (_: Exception) {
            return emptyList()
        }
    }
    if (speeds.size < 4) return emptyList()
    // Of equally fast ones the last: Android uses the first ones the most.
    return speeds.keys.sortedWith(compareByDescending<Int> { speeds[it] }.thenByDescending { it })
        .take(speeds.size / 2).sorted()
}
