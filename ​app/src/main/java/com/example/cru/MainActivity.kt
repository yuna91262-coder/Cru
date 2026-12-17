package com.example.cru

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity

class MainActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val statusText: TextView = findViewById(R.id.statusText)
        statusText.text = "Tap to speak"
    }
}
package com.example.cru

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import com.alphacephei.vosk.Model
import com.alphacephei.vosk.Recognizer
import com.alphacephei.vosk.StorageService
import com.alphacephei.vosk.android.PermissionListener
import com.alphacephei.vosk.android.StorageService
import org.vosk.LibVosk
import org.vosk.LogLevel

class MainActivity : AppCompatActivity(), PermissionListener {

    private var statusText: TextView? = null
    private var model: Model? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        statusText = findViewById(R.id.statusText)

        try {
            StorageService.init(this, "android-models/vosk-model-small-en-in-0.4",
            { model: Model ->
                this.model = model
                
                statusText?.text = "Model loaded. Tap to speak."

            },
            { exception: Exception ->
                statusText?.text = "Failed to load model."
            }
        )
        } catch (e: Exception) {
            statusText?.text = "Error initializing model."
        }
    }
}
