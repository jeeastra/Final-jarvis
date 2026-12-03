package com.example

import android.content.ContentValues
import android.net.Uri
import android.os.Bundle
import android.provider.MediaStore
import android.util.Base64
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.example.service.JarvisService

// Transparent activity capturing a photo via MediaStore URI without needing CAMERA permission
class CameraActivity : ComponentActivity() {
    private var photoUri: Uri? = null
    private var question: String = ""

    private val takePicture = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = photoUri
        if (ok && uri != null) {
            runCatching {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val bytes = stream.readBytes()
                    val b64 = Base64.encodeToString(bytes, Base64.NO_WRAP)
                    JarvisService.instance?.dispatchPhotoResult(b64, question)
                }
            }
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        question = intent.getStringExtra("question") ?: "Is photo me kya hai Hinglish me batao"
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, "jarvis_${System.currentTimeMillis()}.jpg")
            put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
        }
        val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
        photoUri = uri
        if (uri != null) {
            takePicture.launch(uri)
        } else {
            finish()
        }
    }
}
