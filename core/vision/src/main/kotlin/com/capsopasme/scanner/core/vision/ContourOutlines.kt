package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.NormPoint
import com.capsopasme.scanner.core.model.Quad
import org.opencv.core.Core
import org.opencv.core.Mat
import org.opencv.core.MatOfInt
import org.opencv.core.MatOfPoint
import org.opencv.core.MatOfPoint2f
import org.opencv.core.Size
import org.opencv.geometry.Geometry
import org.opencv.imgproc.Imgproc

/**
 * Finds four-sided shapes the classic way, from edges and brightness. This covers what the network
 * tends to miss: book pages, dark covers and pages with a hard shadow across them.
 */
internal class ContourOutlines(private val thorough: Boolean) {
    private class Edges(val channel: Int, val low: Double, val high: Double)

    /** [lab] is a smoothed image in the Lab colour space. */
    fun find(lab: Mat): List<Quad> = matScope {
        val found = ArrayList<Quad>()
        val channels = List(LAB_CHANNELS) { mat() }
        channels.forEachIndexed { index, channel -> Core.extractChannel(lab, channel, index) }
        val kernel = own(Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0)))
        val mask = mat()
        for (edges in EDGES) {
            Imgproc.Canny(channels[edges.channel], mask, edges.low, edges.high)
            Imgproc.dilate(mask, mask, kernel)
            collect(mask, found)
        }
        if (thorough) {
            for (channel in channels) {
                Imgproc.threshold(channel, mask, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU)
                collect(mask, found)
                Core.bitwise_not(mask, mask)
                collect(mask, found)
            }
        }
        found
    }

    private fun collect(mask: Mat, into: MutableList<Quad>) = matScope {
        val contours = ArrayList<MatOfPoint>()
        val mode = if (thorough) Imgproc.RETR_LIST else Imgproc.RETR_EXTERNAL
        Imgproc.findContours(mask, contours, mat(), mode, Imgproc.CHAIN_APPROX_SIMPLE)
        contours.forEach(::own)
        val imageArea = mask.total().toDouble()
        for (contour in contours) {
            if (contour.total() < Quad.CORNER_COUNT) continue
            val bounds = Geometry.boundingRect(contour)
            if (bounds.area() < MIN_AREA * imageArea) continue
            fourSided(contour, imageArea)?.let { points ->
                into += Quad.ofUnordered(
                    points.map { NormPoint((it.x / mask.cols()).toFloat(), (it.y / mask.rows()).toFloat()) },
                )
            }
        }
    }

    private fun fourSided(contour: MatOfPoint, imageArea: Double) = matScope {
        val order = own(MatOfInt())
        Geometry.convexHull(contour, order)
        val points = contour.toArray()
        val hull = own(MatOfPoint2f(*order.toArray().map { points[it] }.toTypedArray()))
        val area = Geometry.contourArea(hull)
        if (area < MIN_AREA * imageArea || area > MAX_AREA * imageArea) return@matScope null
        val perimeter = Geometry.arcLength(hull, true)
        val simplified = own(MatOfPoint2f())
        for (tolerance in TOLERANCES) {
            Geometry.approxPolyDP(hull, simplified, tolerance * perimeter, true)
            if (simplified.total().toInt() == Quad.CORNER_COUNT) {
                // A shape that loses much of its area when reduced to four corners was not four-sided.
                return@matScope simplified.toList().takeIf { Geometry.contourArea(simplified) > MIN_FILL * area }
            }
            if (simplified.total().toInt() < Quad.CORNER_COUNT) return@matScope null
        }
        null
    }

    private companion object {
        const val LAB_CHANNELS = 3
        const val MIN_AREA = 0.05
        const val MAX_AREA = 0.97
        const val MIN_FILL = 0.8
        val TOLERANCES = doubleArrayOf(.02, .035, .05, .08)
        val EDGES = listOf(
            Edges(channel = 0, low = 20.0, high = 60.0),
            Edges(channel = 0, low = 50.0, high = 150.0),
            Edges(channel = 1, low = 10.0, high = 30.0),
            Edges(channel = 2, low = 10.0, high = 30.0),
        )
    }
}
