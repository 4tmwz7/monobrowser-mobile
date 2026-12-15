package com.voluene.monobrowser.ui.theme

/**
 * Keeps track of which views wear a blur, so that each of them loses it again - also the ones that are no longer the
 * target (another tab or workspace came up while the blur was on). Pure, unit-tested.
 */
class BlurredViews<T>(private val apply: (T, Float) -> Unit, private val clear: (T) -> Unit) {
    private val blurred = LinkedHashMap<T, Float>()

    /** [targets] are blurred by [radiusPx] (0 or less: none is), every other view this class blurred is cleared. */
    fun update(targets: List<T>, radiusPx: Float) {
        val wanted = if (radiusPx > 0f) targets.toSet() else emptySet()
        val gone = blurred.keys.filter { it !in wanted }
        gone.forEach { blurred.remove(it); clear(it) }
        for (view in wanted) {
            if (blurred[view] != radiusPx) {
                blurred[view] = radiusPx
                apply(view, radiusPx)
            }
        }
    }

    fun clearAll() = update(emptyList(), 0f)
}
