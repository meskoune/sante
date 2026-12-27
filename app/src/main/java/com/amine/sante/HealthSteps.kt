package com.amine.sante

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.BloodPressureRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.WeightRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Lecture des pas, du poids et de la montre Kieslect (FC, sommeil, SpO2) depuis Health Connect (Santé Connect), le pont
 * officiel où Google Fit, Samsung Health et Mi Fitness (balance Xiaomi)
 * écrivent sur Android récent, ainsi que l'app Kieslect/GloryFit. Lecture seule, aucun compte, aucun Bluetooth.
 */
object HealthSteps {

    val stepsPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(StepsRecord::class)
    )

    val weightPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(WeightRecord::class)
    )

    /** Montre Kieslect : fréquence cardiaque, sommeil, SpO2. */
    val heartRatePermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(HeartRateRecord::class)
    )
    val sleepPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(SleepSessionRecord::class)
    )
    val spo2Permissions: Set<String> = setOf(
        HealthPermission.getReadPermission(OxygenSaturationRecord::class)
    )
    val watchPermissions: Set<String> =
        heartRatePermissions + sleepPermissions + spo2Permissions

    /** v2.3 : tension artérielle (tensiomètre connecté éventuel). */
    val bpPermissions: Set<String> = setOf(
        HealthPermission.getReadPermission(BloodPressureRecord::class)
    )

    /** Tout est demandé ensemble ; chaque lecture reste contrôlée séparément. */
    val permissions: Set<String> =
        stepsPermissions + weightPermissions + watchPermissions + bpPermissions

    fun isAvailable(context: Context): Boolean =
        HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE

    fun client(context: Context): HealthConnectClient =
        HealthConnectClient.getOrCreate(context)

    private suspend fun granted(context: Context): Set<String> =
        client(context).permissionController.getGrantedPermissions()

    /** Pas autorisés (suffit pour la carte Pas, même sans le poids). */
    suspend fun hasPermission(context: Context): Boolean =
        granted(context).containsAll(stepsPermissions)

    suspend fun hasWeightPermission(context: Context): Boolean =
        granted(context).containsAll(weightPermissions)

    /** Autorisations montre accordées (sous-ensemble, peut être partiel). */
    suspend fun grantedWatchPermissions(context: Context): Set<String> =
        granted(context).intersect(watchPermissions)

    /** Pas par jour, du jour le plus récent (index 0) à il y a 6 jours. */
    suspend fun stepsLast7Days(context: Context): List<Long> {
        val hc = client(context)
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        return (0..6).map { daysAgo ->
            val day = today.minusDays(daysAgo.toLong())
            val start = day.atStartOfDay(zone).toInstant()
            val end = day.plusDays(1).atStartOfDay(zone).toInstant()
            val response = hc.aggregate(
                AggregateRequest(
                    metrics = setOf(StepsRecord.COUNT_TOTAL),
                    timeRangeFilter = TimeRangeFilter.between(start, end)
                )
            )
            response[StepsRecord.COUNT_TOTAL]?: 0L
        }
    }

    /**
     * Pesées des 90 derniers jours écrites dans Santé Connect (par Mi Fitness
     * depuis la balance Xiaomi, par exemple). Une seule valeur par jour :
     * la plus récente de la journée. Retourne (yyyy-MM-dd, kg) trié croissant.
     */
    suspend fun weightsLast90Days(context: Context): List<Pair<String, Double>> {
        val hc = client(context)
        val zone = ZoneId.systemDefault()
        val end = Instant.now()
        val start = end.minus(90, ChronoUnit.DAYS)
        val response = hc.readRecords(
            ReadRecordsRequest(
                recordType = WeightRecord::class,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                ascendingOrder = true,
                pageSize = 1000
            )
        )
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val byDay = LinkedHashMap<String, Double>()
        for (record in response.records) {
            val kg = record.weight.inKilograms
            if (kg!in 40.0..300.0) continue
            val day = LocalDateTime.ofInstant(record.time, zone).format(fmt)
            // Ordre croissant : la dernière pesée du jour écrase les précédentes.
            byDay[day] = kg
        }
        return byDay.entries.map { it.key to it.value }.sortedBy { it.first }
    }

    /** Une nuit de sommeil lue dans Santé Connect. */
    data class SleepInfo(val start: Instant, val end: Instant) {
        val minutes: Long get() = ChronoUnit.MINUTES.between(start, end)
    }

    /**
     * Instantané montre Kieslect (via Santé Connect) : dernières valeurs
     * et moyennes par jour sur 7 jours. Null / vide = pas encore de données,
     * jamais de valeur inventée.
     */
    data class WatchSnapshot(
        val heartRateBpm: Long?,
        val heartRateTime: Instant?,
        val spo2Percent: Double?,
        val spo2Time: Instant?,
        val lastSleep: SleepInfo?,
        val heartRateAvgByDay: Map<String, Long>,
        val sleepMinutesByDay: Map<String, Long>
    ) {
        val hasAnyData: Boolean
            get() = heartRateBpm!= null || spo2Percent!= null || lastSleep!= null
    }

    /**
     * Lit FC, sommeil et SpO2 des 7 derniers jours. Chaque type n'est lu
     * que si son autorisation est accordée ; un échec sur un type
     * n'empêche pas les autres.
     */
    suspend fun watchLast7Days(context: Context): WatchSnapshot {
        val hc = client(context)
        val granted = granted(context)
        val zone = ZoneId.systemDefault()
        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val end = Instant.now()
        val start = end.minus(7, ChronoUnit.DAYS)
        val range = TimeRangeFilter.between(start, end)

        var hrBpm: Long? = null
        var hrTime: Instant? = null
        val hrByDay = LinkedHashMap<String, Long>()
        if (granted.containsAll(heartRatePermissions)) {
            runCatching {
                val records = hc.readRecords(
                    ReadRecordsRequest(
                        recordType = HeartRateRecord::class,
                        timeRangeFilter = range,
                        ascendingOrder = true,
                        pageSize = 1000
                    )
                ).records
                val sums = HashMap<String, Long>()
                val counts = HashMap<String, Long>()
                for (record in records) {
                    for (sample in record.samples) {
                        val bpm = sample.beatsPerMinute
                        if (bpm!in 30..220) continue
                        if (hrTime == null || sample.time.isAfter(hrTime)) {
                            hrTime = sample.time; hrBpm = bpm
                        }
                        val day = LocalDateTime.ofInstant(sample.time, zone).format(fmt)
                        sums[day] = (sums[day]?: 0L) + bpm
                        counts[day] = (counts[day]?: 0L) + 1L
                    }
                }
                for ((day, sum) in sums) {
                    hrByDay[day] = sum / (counts[day]?: 1L)
                }
            }
        }

        var spo2: Double? = null
        var spo2Time: Instant? = null
        if (granted.containsAll(spo2Permissions)) {
            runCatching {
                val records = hc.readRecords(
                    ReadRecordsRequest(
                        recordType = OxygenSaturationRecord::class,
                        timeRangeFilter = range,
                        ascendingOrder = true,
                        pageSize = 1000
                    )
                ).records
                for (record in records) {
                    val value = record.percentage.value
                    if (value!in 50.0..100.0) continue
                    if (spo2Time == null || record.time.isAfter(spo2Time)) {
                        spo2Time = record.time; spo2 = value
                    }
                }
            }
        }

        var lastSleep: SleepInfo? = null
        val sleepByDay = LinkedHashMap<String, Long>()
        if (granted.containsAll(sleepPermissions)) {
            runCatching {
                // Fenêtre élargie : la nuit dernière a commencé hier soir.
                val sleepRange = TimeRangeFilter.between(
                    end.minus(8, ChronoUnit.DAYS), end
                )
                val records = hc.readRecords(
                    ReadRecordsRequest(
                        recordType = SleepSessionRecord::class,
                        timeRangeFilter = sleepRange,
                        ascendingOrder = true,
                        pageSize = 1000
                    )
                ).records
                for (record in records) {
                    val info = SleepInfo(record.startTime, record.endTime)
                    if (info.minutes!in 30..1440) continue
                    if (lastSleep == null || info.end.isAfter(lastSleep!!.end)) {
                        lastSleep = info
                    }
                    // Rattachée au jour du réveil.
                    val day = LocalDateTime.ofInstant(info.end, zone).format(fmt)
                    sleepByDay[day] = (sleepByDay[day]?: 0L) + info.minutes
                }
            }
        }

        return WatchSnapshot(
            heartRateBpm = hrBpm,
            heartRateTime = hrTime,
            spo2Percent = spo2,
            spo2Time = spo2Time,
            lastSleep = lastSleep,
            heartRateAvgByDay = hrByDay,
            sleepMinutesByDay = sleepByDay
        )
    }


    data class BpRow(
        val date: String, val time: String,
        val sys: Int, val dia: Int, val pulse: Int
    )

    suspend fun hasBpPermission(context: Context): Boolean =
        granted(context).containsAll(bpPermissions)

    /** Mesures de tension des 90 derniers jours écrites dans Santé Connect. */
    suspend fun bloodPressureLast90Days(context: Context): List<BpRow> {
        val hc = client(context)
        val zone = ZoneId.systemDefault()
        val end = Instant.now()
        val start = end.minus(90, ChronoUnit.DAYS)
        val response = hc.readRecords(
            ReadRecordsRequest(
                recordType = BloodPressureRecord::class,
                timeRangeFilter = TimeRangeFilter.between(start, end),
                ascendingOrder = true,
                pageSize = 1000
            )
        )
        val dateFmt = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        val timeFmt = DateTimeFormatter.ofPattern("HH:mm")
        return response.records.mapNotNull { record ->
            val sys = record.systolic.inMillimetersOfMercury.toInt()
            val dia = record.diastolic.inMillimetersOfMercury.toInt()
            if (sys!in 60..260 || dia!in 30..180) null
            else {
                val local = LocalDateTime.ofInstant(record.time, zone)
                BpRow(local.format(dateFmt), local.format(timeFmt), sys, dia, 0)
            }
        }
    }
}
