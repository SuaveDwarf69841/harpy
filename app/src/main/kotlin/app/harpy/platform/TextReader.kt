package app.harpy.platform

import android.graphics.Bitmap

/** Some text and where it sits, as if the page had been photographed perfectly straight. */
data class TextPiece(val text: String, val left: Float, val middle: Float, val height: Float)

fun interface TextReader {
    /** The text in [picture], or an empty list when there is none or it can't be read. */
    suspend fun read(picture: Bitmap): List<TextPiece>

    companion object {
        /** A test may put its own reader here, because the real one only runs on a phone. */
        var current: TextReader = TextReader { emptyList() }
    }
}
