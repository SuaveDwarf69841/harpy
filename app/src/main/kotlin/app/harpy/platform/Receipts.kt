package app.harpy.platform

import android.content.Context
import java.io.File

/** Where receipt photos live. Expense.receiptFile holds a file name inside this folder. */
object Receipts {
    fun dir(context: Context): File = File(context.filesDir, "receipts").apply { mkdirs() }
    fun file(context: Context, name: String): File = File(dir(context), name)
}
