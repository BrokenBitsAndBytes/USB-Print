package com.github.brotherprint.model

enum class PaperSize(
    val displayName: String,
    val widthInches: Float,
    val heightInches: Float
) {
    LETTER("Letter (8.5 × 11 in)", 8.5f, 11.0f),
    A4("A4 (210 × 297 mm)", 8.27f, 11.69f),
    LEGAL("Legal (8.5 × 14 in)", 8.5f, 14.0f)
}

enum class PageOrientation(val displayName: String) {
    AUTO("Auto (Match Document)"),
    PORTRAIT("Portrait"),
    LANDSCAPE("Landscape")
}

enum class ScalePolicy(val displayName: String) {
    FIT_PAGE("Fit to Page (Maintain Aspect)"),
    FILL_PAGE("Fill Page (Zoom to Margin)"),
    ACTUAL_SIZE("Actual Size (100%)")
}

enum class PrintResolution(val dpi: Int, val displayName: String) {
    DPI_300(300, "300 DPI (Fast)"),
    DPI_600(600, "600 DPI (High Quality)")
}

enum class DuplexMode(val displayName: String, val pclCode: Int) {
    SIMPLEX("1-Sided", 0),
    DUPLEX_LONG_EDGE("2-Sided (Long)", 1),
    DUPLEX_SHORT_EDGE("2-Sided (Short)", 2)
}

data class PrintSettings(
    val paperSize: PaperSize = PaperSize.LETTER,
    val orientation: PageOrientation = PageOrientation.AUTO,
    val scalePolicy: ScalePolicy = ScalePolicy.FIT_PAGE,
    val resolution: PrintResolution = PrintResolution.DPI_300,
    val duplex: DuplexMode = DuplexMode.SIMPLEX,
    val copies: Int = 1
)
