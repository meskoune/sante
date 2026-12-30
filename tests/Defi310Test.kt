package com.amine.sante

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos

/** v3.1.0 : défi doux 14 jours + compteur caméra (logique pure). */
class Defi310Test {

    @Test
    fun programmeExact14Jours() {
        fun targets(day: Int) = Defi310Logic.planForDay(day).targets
        assertEquals(Defi310Logic.Targets(10, 10, 6, 20, 20), targets(1))
        assertEquals(Defi310Logic.Targets(10, 10, 6, 20, 20), targets(3))
        assertEquals(Defi310Logic.Targets(12, 12, 7, 25, 25), targets(5))
        assertEquals(Defi310Logic.Targets(12, 12, 7, 25, 25), targets(8))
        assertEquals(Defi310Logic.Targets(14, 14, 8, 30, 30), targets(10))
        assertEquals(Defi310Logic.Targets(14, 14, 8, 30, 30), targets(12))
        assertEquals(Defi310Logic.Targets(15, 15, 8, 35, 35), targets(14))
        for (day in listOf(2, 4)) {
            val plan = Defi310Logic.planForDay(day)
            assertEquals(Defi310Logic.DayType.WALK, plan.type)
            assertEquals(15, plan.walkMinMin)
            assertEquals(25, plan.walkMinMax)
        }
        for (day in listOf(6, 9, 11, 13)) {
            val plan = Defi310Logic.planForDay(day)
            assertEquals(Defi310Logic.DayType.WALK, plan.type)
            assertEquals(20, plan.walkMinMin)
            assertEquals(30, plan.walkMinMax)
        }
        assertEquals(
            Defi310Logic.DayType.REST,
            Defi310Logic.planForDay(7).type
        )
    }

    @Test
    fun adaptationSelonEffortDouleur() {
        assertEquals(Defi310Logic.Adaptation.REDUCE,
            Defi310Logic.adaptation(6, pain = true, completed = true, easyStreakBefore = 0))
        assertEquals(Defi310Logic.Adaptation.REDUCE,
            Defi310Logic.adaptation(9, pain = false, completed = true, easyStreakBefore = 0))
        assertEquals(Defi310Logic.Adaptation.REPEAT,
            Defi310Logic.adaptation(6, pain = false, completed = false, easyStreakBefore = 0))
        assertEquals(Defi310Logic.Adaptation.REPEAT,
            Defi310Logic.adaptation(8, pain = false, completed = true, easyStreakBefore = 0))
        assertEquals(Defi310Logic.Adaptation.PROGRESS,
            Defi310Logic.adaptation(7, pain = false, completed = true, easyStreakBefore = 0))
        assertEquals(Defi310Logic.Adaptation.PROGRESS,
            Defi310Logic.adaptation(5, pain = false, completed = true, easyStreakBefore = 0))
        assertEquals(Defi310Logic.Adaptation.PROGRESS_FAST,
            Defi310Logic.adaptation(5, pain = false, completed = true, easyStreakBefore = 1))
        // La douleur prime même sur une séance facile.
        assertEquals(Defi310Logic.Adaptation.REDUCE,
            Defi310Logic.adaptation(4, pain = true, completed = true, easyStreakBefore = 2))
    }

    @Test
    fun ciblesProposees() {
        val day1 = Defi310Logic.planForDay(1).targets!!
        assertEquals(
            Defi310Logic.Targets(8, 8, 5, 16, 16),
            Defi310Logic.proposedNextTargets(
                1, day1, Defi310Logic.Adaptation.REDUCE
            )
        )
        assertEquals(day1, Defi310Logic.proposedNextTargets(
            1, day1, Defi310Logic.Adaptation.REPEAT
        ))
        assertNull(Defi310Logic.proposedNextTargets(
            1, day1, Defi310Logic.Adaptation.PROGRESS
        ))
        // Facile deux fois : on saute à l'étape d'après (jour 5).
        assertEquals(
            Defi310Logic.Targets(12, 12, 7, 25, 25),
            Defi310Logic.proposedNextTargets(
                1, day1, Defi310Logic.Adaptation.PROGRESS_FAST
            )
        )
        assertEquals(0, Defi310Logic.progressPercent(0))
        assertEquals(50, Defi310Logic.progressPercent(7))
        assertEquals(100, Defi310Logic.progressPercent(14))
    }

    @Test
    fun etatDefiJsonEtCalendrier() {
        val state = JSONObject()
            .put("status", "active")
            .put("start", "2027-01-01")
            .put("shift", 1)
            .put("days", JSONObject()
                .put("1", JSONObject().put("status", "done")
                    .put("effort", 5))
                .put("2", JSONObject().put("status", "walk"))
                .put("3", JSONObject().put("status", "missed")))
            .put("overrideDay", 5)
            .put("overrideTargets", Data310.targetsToJson(
                Defi310Logic.Targets(8, 8, 5, 16, 16)
            ))
        assertEquals(3, Data310.resolvedCount(state))
        assertEquals(4, Data310.nextDay(state))
        // Jour 4 prévu : début + 3 jours + décalage 1 = 5 janvier.
        assertEquals("2027-01-05", Data310.dueDate(state, 4))
        // Remplacement d'adaptation appliqué au jour 5 seulement.
        assertEquals(
            Defi310Logic.Targets(8, 8, 5, 16, 16),
            Data310.effectiveTargets(state, 5)
        )
        assertEquals(
            Defi310Logic.Targets(10, 10, 6, 20, 20),
            Data310.effectiveTargets(state, 3)
        )
        // Aller-retour JSON (base de la sauvegarde/restauration).
        val restored = JSONObject(state.toString())
        assertEquals(3, Data310.resolvedCount(restored))
        assertEquals("2027-01-05", Data310.dueDate(restored, 4))
        val summary = Data310.archiveSummary(state, "stopped")
        assertEquals(1, summary.optInt("sessions"))
        assertEquals(1, summary.optInt("walks"))
        assertEquals(5.0, summary.optDouble("avgEffort"), 0.001)
    }

    @Test
    fun classementBougerFrAr() {
        assertEquals("bouger",
            EssentielLogic.classify("🏃 Défi doux 14 jours"))
        assertEquals("bouger",
            EssentielLogic.classify("🏃 تحدي لطيف لمدة 14 يومًا"))
        // Le défi 32 jours reste dans Jeûner.
        assertEquals("jeuner",
            EssentielLogic.classify("🌙 Défi 32 jours avant le Ramadan"))
    }

    private fun feedSine(
        counter: PushupCounter, cycles: Int, periodMs: Long,
        amplitude: Float = 0.18f
    ) {
        var t = 0L
        val total = cycles * periodMs
        while (t <= total) {
            val signal = 0.5f -
                amplitude * cos(2 * PI * t / periodMs).toFloat()
            counter.feed(signal, t)
            t += 50
        }
    }

    @Test
    fun compteurCyclesComplets() {
        val counter = PushupCounter()
        feedSine(counter, cycles = 5, periodMs = 2000)
        assertEquals(5, counter.count)
    }

    @Test
    fun compteurBruitEtDemiMouvements() {
        // Bruit de faible amplitude : aucun compte.
        val noise = PushupCounter()
        feedSine(noise, cycles = 6, periodMs = 1000, amplitude = 0.03f)
        assertEquals(0, noise.count)
        // Descente complète sans remontée complète : aucun compte,
        // puis remontée complète : un compte.
        val counter = PushupCounter()
        var t = 0L
        fun feed(signal: Float, durationMs: Long) {
            var elapsed = 0L
            while (elapsed <= durationMs) {
                counter.feed(signal, t)
                t += 50
                elapsed += 50
            }
        }
        feed(0.32f, 300)   // haut
        feed(0.68f, 500)   // bas
        feed(0.52f, 500)   // remontée partielle seulement
        feed(0.68f, 500)   // redescend
        assertEquals(0, counter.count)
        feed(0.32f, 500)   // remontée complète
        assertEquals(1, counter.count)
        // Signal absent ignoré.
        assertFalse(counter.feed(null, t + 1000))
        assertEquals(1, counter.count)
    }

    @Test
    fun compteurAntiRebond() {
        // Cycles très rapides (400 ms) : l'anti-rebond de 700 ms
        // empêche de compter chaque oscillation.
        val counter = PushupCounter()
        feedSine(counter, cycles = 10, periodMs = 400)
        assertTrue("count=${counter.count}", counter.count in 1..5)
    }

    @Test
    fun centroideMouvement() {
        val w = 64
        val h = 48
        val prev = IntArray(w * h) { 100 }
        val curr = IntArray(w * h) { 100 }
        for (y in 30..39) for (x in 20..43) curr[y * w + x] = 220
        val centroid = Motion310.motionCentroid(prev, curr, w, h)
        assertTrue(centroid != null)
        assertEquals(0.72f, centroid!!.second, 0.05f)
        // Images identiques : rien.
        assertNull(Motion310.motionCentroid(prev, prev, w, h))
        // Tout change (téléphone qui bouge) : rejeté.
        val allChanged = IntArray(w * h) { 240 }
        assertNull(Motion310.motionCentroid(prev, allChanged, w, h))
        // Rotation de l'image capteur.
        assertEquals(0.7f,
            Motion310.verticalCoordinate(0.3f, 0.7f, 0), 0.001f)
        assertEquals(0.7f,
            Motion310.verticalCoordinate(0.3f, 0.7f, 90), 0.001f)
        assertEquals(0.3f,
            Motion310.verticalCoordinate(0.3f, 0.7f, 180), 0.001f)
        assertEquals(0.3f,
            Motion310.verticalCoordinate(0.3f, 0.7f, 270), 0.001f)
    }
}
