package com.mca.rho

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.MutableLiveData
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/** Keep the in-flight scan across rotation. The captured image is deleted on every completion path. */
class CardPhotoScanner(application: Application) : AndroidViewModel(application) {
    val result = MutableLiveData<Result<CardScan>?>()
    var busy = false
        private set
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    fun read(uri: Uri) {
        if (busy) return
        busy = true
        val context = getApplication<Application>()
        fun cleanup() { busy = false; runCatching { context.contentResolver.delete(uri, null, null) } }
        try {
            recognizer.process(InputImage.fromFilePath(context, uri))
                .addOnSuccessListener { result.value = Result.success(CardTextParser.parse(it.text)) }
                .addOnFailureListener { result.value = Result.failure(it) }
                .addOnCompleteListener { cleanup() }
        } catch (error: Exception) {
            cleanup()
            result.value = Result.failure(error)
        }
    }

    override fun onCleared() { recognizer.close() }
}
