package com.capsopasme.scanner.core.vision

import com.capsopasme.scanner.core.model.Quad
import kotlin.math.sqrt
import org.opencv.core.Mat
import org.opencv.core.Size
import org.opencv.imgproc.Imgproc

/** An outline and how much evidence supports it. */
data class ScoredOutline(val quad: Quad, val score: Float)

/**
 * Chooses the outline of the page in an image.
 *
 * The network and the classic detector both propose outlines; each proposal is then judged by how
 * well its sides follow real edges and how corner-like its corners look. On 180 held-out photos
 * this raised accurate outlines from 62% for the network alone to 81%. See docs/detection.md.
 */
internal class OutlineFinder(private val profile: Profile) {
    enum class Profile(val blur: Double, val edgeReach: Int, val refineReach: Int, val thorough: Boolean) {
        /** For a captured photo, 640 pixels on its long side. */
        Still(blur = 5.0, edgeReach = 3, refineReach = 6, thorough = true),

        /** For the live preview, 320 pixels on its long side. */
        Live(blur = 3.0, edgeReach = 2, refineReach = 4, thorough = false),
    }

    private val contours = ContourOutlines(profile.thorough)
    private val edges = EdgeMap()

    /** [bgr] is a small upright image; [views] are heatmaps of the same image, turned upright. */
    fun find(bgr: Mat, views: List<CornerHeatmap>): ScoredOutline? = matScope {
        val aspect = bgr.cols().toFloat() / bgr.rows()
        val lab = mat()
        Imgproc.cvtColor(bgr, lab, Imgproc.COLOR_BGR2Lab)
        val smooth = mat()
        Imgproc.GaussianBlur(lab, smooth, Size(CONTOUR_BLUR, CONTOUR_BLUR), 0.0)

        val mean = CornerHeatmap.mean(views)
        val strongest = CornerHeatmap.max(views)
        val maps = if (views.size > 1) views + mean else views
        val candidates = ArrayList<Quad>()
        for (map in maps) candidates.addDistinct(CornerPeaks.outlines(CornerPeaks.find(map)), aspect)
        candidates.addDistinct(contours.find(smooth).asSequence(), aspect)
        if (candidates.isEmpty()) return@matScope null

        if (profile.blur != CONTOUR_BLUR) Imgproc.GaussianBlur(lab, smooth, Size(profile.blur, profile.blur), 0.0)
        edges.load(smooth)
        val best = candidates.map { ScoredOutline(it, score(it, mean, strongest)) }.maxBy { it.score }

        val refined = edges.refine(best.quad, profile.refineReach)
        val improves = OutlineShape.isPlausible(refined, aspect) &&
            edges.support(refined, 1).mean >= edges.support(best.quad, 1).mean
        if (improves) best.copy(quad = refined) else best
    }

    private fun MutableList<Quad>.addDistinct(outlines: Sequence<Quad>, aspect: Float) {
        for (outline in outlines) {
            if (none { it.maxCornerDistance(outline) <= DUPLICATE } && OutlineShape.isPlausible(outline, aspect)) {
                add(outline)
            }
        }
    }

    private fun score(quad: Quad, mean: CornerHeatmap, strongest: CornerHeatmap): Float {
        val support = edges.support(quad, profile.edgeReach)
        val corners = quad.corners
        val corner = corners.sumOf { mean.around(it.x, it.y).toDouble() }.toFloat() / Quad.CORNER_COUNT
        val weakest = corners.minOf { strongest.around(it.x, it.y) }
        return 2 * support.mean + support.weakest + 3 * corner + weakest + 2 * sqrt(quad.area)
    }

    private companion object {
        const val CONTOUR_BLUR = 5.0
        const val DUPLICATE = 0.012f
    }
}
