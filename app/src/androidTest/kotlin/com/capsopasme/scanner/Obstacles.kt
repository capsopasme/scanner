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

    /**
     * What sticks out from under the edge of a list, or from under a bar, looks small until the list is
     * scrolled. Lists that fit on the screen do not count as scrollable, so their buttons are still checked.
     */
    private fun AccessibilityViewCheckResult.isHalfScrolledAway() = accessibilityHierarchyCheck == TouchTargetSizeCheck::class.java &&
        generateSequence(element?.parentView) { it.parentView }.any { it.isScrollable == true }

    private fun AccessibilityViewCheckResult.describe() =
        "${accessibilityHierarchyCheck.simpleName}: $message ${element?.run { "“$contentDescription” “$text” $boundsInScreen" }}"
}
