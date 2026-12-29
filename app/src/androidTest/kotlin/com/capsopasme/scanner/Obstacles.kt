package com.capsopasme.scanner

import androidx.annotation.RequiresApi
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityCheckResult.AccessibilityCheckResultType
import com.google.android.apps.common.testing.accessibility.framework.AccessibilityViewCheckResult
import com.google.android.apps.common.testing.accessibility.framework.checks.TouchTargetSizeCheck
import com.google.android.apps.common.testing.accessibility.framework.integrations.espresso.AccessibilityValidator

/** Finds what a screen reader or a finger would have trouble with. */
@RequiresApi(34)
internal object Obstacles {
    fun finder(onFound: (String) -> Unit): AccessibilityValidator = AccessibilityValidator()
        .setRunChecksFromRootView(true)
        .setCaptureScreenshots(true)
        .setThrowExceptionFor(null)
        .addCheckListener { _, results ->
            results.filter { it.type == AccessibilityCheckResultType.ERROR && !it.isHalfScrolledAway() }.forEach { onFound(it.describe()) }
        }

    /** What sticks out from under the edge of a list looks small, but only until the list is scrolled. */
    private fun AccessibilityViewCheckResult.isHalfScrolledAway(): Boolean {
        val element = element ?: return false
        if (accessibilityHierarchyCheck != TouchTargetSizeCheck::class.java) return false
        val list = generateSequence(element.parentView) { it.parentView }.find { it.isScrollable == true } ?: return false
        val (inside, all) = element.boundsInScreen to list.boundsInScreen
        return inside.bottom > all.bottom - MARGIN || inside.top < all.top + MARGIN
    }

    private fun AccessibilityViewCheckResult.describe() =
        "${accessibilityHierarchyCheck.simpleName}: $message ${element?.run { "“$contentDescription” “$text” $boundsInScreen" }}"

    /** About the height of a button on the emulators, in pixels. */
    private const val MARGIN = 130
}
