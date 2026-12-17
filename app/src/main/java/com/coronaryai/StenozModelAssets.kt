package com.coronaryai

import android.content.Context
import java.io.File
import java.io.FileOutputStream

/**
 * Installs the two bundled research ONNX files into app-private storage.
 * The APK build workflow places these files in assets/models/.
 */
object StenozModelAssets {
    private val modelNames = listOf("stenosis_unet.onnx", "vessel_unet.onnx")

    @Synchronized
    fun install(context: Context): Map<String, File> {
        val directory = File(context.filesDir, "stenoz_models")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IllegalStateException("Cannot create private model directory.")
        }

        return modelNames.associateWith { name ->
            val target = File(directory, name)
            if (!target.exists() || target.length() < 1_000_000L) {
                val temporary = File(directory, "$name.tmp")
                try {
                    context.assets.open("models/$name").use { input ->
                        FileOutputStream(temporary).use { output -> input.copyTo(output) }
                    }
                    require(temporary.length() >= 1_000_000L) {
                        "Bundled model $name is missing or incomplete."
                    }
                    if (target.exists() && !target.delete()) {
                        throw IllegalStateException("Cannot replace model file $name.")
                    }
                    if (!temporary.renameTo(target)) {
                        throw IllegalStateException("Cannot finalize model file $name.")
                    }
                } finally {
                    if (temporary.exists()) temporary.delete()
                }
            }
            target
        }
    }
}
