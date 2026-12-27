package com.amine.sante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** v2.9.9 : logique pure de l'interface Essentiel. */
class EssentielTest {

    @Test
    fun routeFractionBornes() {
        assertEquals(0f, EssentielLogic.routeFraction(null, 90.0, 70.0))
        assertEquals(0f, EssentielLogic.routeFraction(90.0, 90.0, 70.0))
        assertEquals(0.5f, EssentielLogic.routeFraction(80.0, 90.0, 70.0))
        assertEquals(1f, EssentielLogic.routeFraction(70.0, 90.0, 70.0))
        assertEquals(1f, EssentielLogic.routeFraction(65.0, 90.0, 70.0))
        assertEquals(0f, EssentielLogic.routeFraction(95.0, 90.0, 70.0))
    }

    @Test
    fun paliersRoute() {
        // Route fictive 90 -> 70 : les paliers suivent l'utilisateur.
        assertNull(EssentielLogic.palier(null, 90.0, 70.0))
        assertEquals(90.0, EssentielLogic.palier(89.0, 90.0, 70.0)!!, 0.0)
        assertEquals(85.0, EssentielLogic.palier(85.0, 90.0, 70.0)!!, 0.0)
        assertEquals(80.0, EssentielLogic.palier(79.9, 90.0, 70.0)!!, 0.0)
        assertEquals(70.0, EssentielLogic.palier(70.0, 90.0, 70.0)!!, 0.0)
        assertEquals(70.0, EssentielLogic.palier(68.0, 90.0, 70.0)!!, 0.0)
        assertNull(EssentielLogic.palier(80.0, null, null))
    }

    @Test
    fun classementSectionsFrAr() {
        assertEquals("manger",
            EssentielLogic.classify("🍽️ Journal des repas"))
        assertEquals("manger",
            EssentielLogic.classify("🧮 Mes calories et macros (en douceur)"))
        assertEquals("manger",
            EssentielLogic.classify("🧺 Courses 5-4-3-2-1"))
        assertEquals("bouger",
            EssentielLogic.classify("🗺️ Mes marches GPS"))
        assertEquals("bouger",
            EssentielLogic.classify("🤸 Étirements guidés 5 minutes"))
        assertEquals("jeuner",
            EssentielLogic.classify("⏰ Jeûne intermittent progressif"))
        assertEquals("jeuner",
            EssentielLogic.classify("🌙 Défi 32 jours avant le Ramadan"))
        assertEquals("suivi",
            EssentielLogic.classify("🩺 Tension artérielle"))
        assertEquals("suivi",
            EssentielLogic.classify("🩸 Glycémie"))
        assertEquals("suivi",
            EssentielLogic.classify("📏 Mensurations"))
        assertEquals("bienetre",
            EssentielLogic.classify("Coach IA"))
        assertEquals("bienetre",
            EssentielLogic.classify("😴 Mon sommeil"))
        assertEquals("bienetre",
            EssentielLogic.classify("🫁 Respiration et relaxation"))
        // Arabe
        assertEquals("manger",
            EssentielLogic.classify("🍽️ يوميات الوجبات"))
        assertEquals("jeuner",
            EssentielLogic.classify("⏰ الصيام المتقطع التدريجي"))
        assertEquals("suivi",
            EssentielLogic.classify("🩺 ضغط الدم"))
        assertEquals("bouger",
            EssentielLogic.classify("🏃 حصص الرياضة"))
    }
}
