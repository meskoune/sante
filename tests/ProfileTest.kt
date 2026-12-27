package com.amine.sante

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** v3.0.0 : profil générique, migration et route dynamique. */
class ProfileTest {

    @Test
    fun freshInstallGetsNoPersonalDefaults() {
        val m = ProfileLogic.migration(
            hasExistingData = false,
            hasStart = false, hasTarget = false, hasHeight = false,
            hasAge = false, hasWeatherCity = false, hasProteinGoal = false
        )
        assertNull(m.startKg)
        assertNull(m.targetKg)
        assertNull(m.heightCm)
        assertNull(m.ageYears)
        assertNull(m.weatherCity)
        assertNull(m.proteinGoal)
    }

    @Test
    fun existingInstallKeepsPreviousEffectiveValues() {
        val m = ProfileLogic.migration(
            hasExistingData = true,
            hasStart = false, hasTarget = false, hasHeight = false,
            hasAge = false, hasWeatherCity = false, hasProteinGoal = false
        )
        assertEquals(125.0, m.startKg!!, 0.0)
        assertEquals(100.0, m.targetKg!!, 0.0)
        assertEquals(194, m.heightCm)
        assertEquals(46, m.ageYears)
        assertEquals("Marrakech", m.weatherCity)
        assertEquals(120, m.proteinGoal)
    }

    @Test
    fun migrationNeverOverwritesExistingKeys() {
        val m = ProfileLogic.migration(
            hasExistingData = true,
            hasStart = true, hasTarget = true, hasHeight = true,
            hasAge = true, hasWeatherCity = true, hasProteinGoal = true
        )
        assertNull(m.startKg)
        assertNull(m.targetKg)
        assertNull(m.heightCm)
        assertNull(m.ageYears)
        assertNull(m.weatherCity)
        assertNull(m.proteinGoal)
    }

    @Test
    fun dynamicPaliersFollowUserRoute() {
        assertEquals(
            listOf(90.0, 85.0, 80.0, 75.0, 70.0),
            ProfileLogic.paliers(90.0, 70.0)
        )
        assertEquals(
            listOf(125.0, 120.0, 115.0, 110.0, 105.0, 100.0),
            ProfileLogic.paliers(125.0, 100.0)
        )
        // Route longue : pas élargi, au plus 6 arrêts lisibles.
        val long = ProfileLogic.paliers(150.0, 60.0)
        assertTrue(long.size <= 6)
        assertEquals(150.0, long.first(), 0.0)
        assertEquals(60.0, long.last(), 0.0)
        // Sans profil : aucun palier inventé.
        assertTrue(ProfileLogic.paliers(null, null).isEmpty())
        assertTrue(ProfileLogic.paliers(70.0, 90.0).isEmpty())
    }

    @Test
    fun dynamicPalierAndNext() {
        assertEquals(90.0, ProfileLogic.palier(89.0, 90.0, 70.0)!!, 0.0)
        assertEquals(85.0, ProfileLogic.palier(85.0, 90.0, 70.0)!!, 0.0)
        assertEquals(80.0, ProfileLogic.palier(79.9, 90.0, 70.0)!!, 0.0)
        assertEquals(70.0, ProfileLogic.palier(68.0, 90.0, 70.0)!!, 0.0)
        assertNull(ProfileLogic.palier(null, 90.0, 70.0))
        assertNull(ProfileLogic.palier(80.0, null, null))
        assertEquals(85.0, ProfileLogic.nextPalier(89.0, 90.0, 70.0)!!, 0.0)
        assertNull(ProfileLogic.nextPalier(70.0, 90.0, 70.0))
    }

    @Test
    fun routeFractionDynamicAndEmptySafe() {
        assertEquals(0f, ProfileLogic.routeFraction(null, 90.0, 70.0))
        assertEquals(0f, ProfileLogic.routeFraction(90.0, 90.0, 70.0))
        assertEquals(0.5f, ProfileLogic.routeFraction(80.0, 90.0, 70.0))
        assertEquals(1f, ProfileLogic.routeFraction(65.0, 90.0, 70.0))
        assertEquals(0f, ProfileLogic.routeFraction(80.0, null, null))
    }

    @Test
    fun profileValidation() {
        assertTrue(ProfileLogic.isValid(90.0, 70.0, 175))
        assertFalse(ProfileLogic.isValid(null, 70.0, 175))
        assertFalse(ProfileLogic.isValid(90.0, null, 175))
        assertFalse(ProfileLogic.isValid(90.0, 70.0, 0))
        assertFalse(ProfileLogic.isValid(70.0, 90.0, 175))
        assertFalse(ProfileLogic.isValid(90.0, 90.0, 175))
    }

    @Test
    fun oldAndNewBackupIdentifiersAccepted() {
        assertTrue(ProfileLogic.isBackupAppId("AmineSante"))
        assertTrue(ProfileLogic.isBackupAppId("Sante"))
        assertTrue(ProfileLogic.isBackupAppId("Santé"))
        assertFalse(ProfileLogic.isBackupAppId("AutreApp"))
        assertFalse(ProfileLogic.isBackupAppId(null))
    }
}
