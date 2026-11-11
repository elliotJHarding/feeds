package com.harding.feeds.ui.charts

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The day chart's label layout. Each label sits on its mark where it fits, and two marks close
 * together, such as a catnap just after a nap, push their labels apart rather than overlap them.
 * Every label is 10 high with a gap of 2.
 */
class SpreadLabelsTest {

    private fun spread(vararg centres: Float, bottom: Float = 100f) =
        spreadLabels(centres.toList(), List(centres.size) { 10f }, gap = 2f, top = 0f, bottom = bottom)

    @Test
    fun `labels with room sit centred on their marks`() {
        assertEquals(listOf(15f, 45f), spread(20f, 50f))
    }

    @Test
    fun `a label too close to the one above it moves down`() {
        assertEquals(listOf(15f, 27f), spread(20f, 24f))
    }

    @Test
    fun `labels that run off the bottom move back up`() {
        assertEquals(listOf(78f, 90f), spread(94f, 96f))
    }

    @Test
    fun `the result keeps the order the labels came in`() {
        assertEquals(listOf(45f, 15f), spread(50f, 20f))
    }
}
