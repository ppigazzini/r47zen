package io.github.ppigazzini.r47zen.core.geometry

// Scale a label's design pixels to a fractional size in four steps: magnify
// them four times by TriangulationMagnifier; cut the 4x surface to ink and paper
// at its outline; lay DesignPixelGuards over the cut; and reduce it to the
// device size with AreaReducer. The cut is hard, so the reduction's averaging
// is the label's only antialiasing and no step blurs an edge.
internal object PixelLabelScaler {
    // The grid every step works on: two doublings of the design pixels.

    // The triangulated surface crosses this level at the outline.
    private const val OUTLINE = 0.5f

    fun scale(pixels: DesignPixels, scaleX: Float, scaleY: Float): DeviceCoverage {
        val coverage = cut(TriangulationMagnifier.magnify(pixels))
        DesignPixelGuards.apply(pixels, coverage)
        val magnification = MagnifiedImage.MAGNIFICATION
        return AreaReducer.reduce(coverage, scaleX / magnification, scaleY / magnification)
    }

    private fun cut(surface: MagnifiedImage): MagnifiedImage {
        val ink = FloatArray(surface.values.size) { if (surface.values[it] >= OUTLINE) 1f else 0f }
        return MagnifiedImage(ink, surface.width, surface.height)
    }
}
