package com.metriowl.sdk.support.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MessengerMotionTest {
    @Test
    fun animatorScaleZeroMeansReducedMotion() {
        assertTrue(MessengerMotion.isReduced(0f))
        assertFalse(MessengerMotion.isReduced(1f))
        assertFalse(MessengerMotion.isReduced(0.5f))
        assertFalse(MessengerMotion.isReduced(10f))
    }

    @Test
    fun reducedMotionUsesAShortCrossFade() {
        assertEquals(MessengerMotion.Kind.CrossFade, MessengerMotion.kind(reduceMotion = true))
        assertTrue(MessengerMotion.isCrossFade(true))
        assertEquals(180, MessengerMotion.CROSS_FADE_MILLIS)
    }

    @Test
    fun normalMotionUsesTheSpringScale() {
        assertEquals(MessengerMotion.Kind.SpringScale, MessengerMotion.kind(reduceMotion = false))
        assertFalse(MessengerMotion.isCrossFade(false))
    }

    @Test
    fun transitionsAreDifferentForBothModes() {
        assertTrue(MessengerMotion.chatEnter(true) != MessengerMotion.chatEnter(false))
        assertTrue(MessengerMotion.chatExit(true) != MessengerMotion.chatExit(false))
    }

    @Test
    fun appearanceFollowsTheSystemOnlyWhenAutomatic() {
        assertTrue(MetriOwlAppearance.Automatic.isDark(true))
        assertFalse(MetriOwlAppearance.Automatic.isDark(false))
        assertFalse(MetriOwlAppearance.Light.isDark(true))
        assertTrue(MetriOwlAppearance.Dark.isDark(false))
    }
}
