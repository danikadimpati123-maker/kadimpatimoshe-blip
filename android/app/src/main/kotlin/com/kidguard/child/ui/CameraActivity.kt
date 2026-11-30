package com.kidguard.child.ui

import android.os.Bundle
import android.util.Log
import android.widget.ImageButton
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.kidguard.child.R

/** Native implementation for the camera preview controls. */
class CameraActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Log.d("KidGuardCamera", "CameraActivity created")
        setContentView(R.layout.activity_camera)

        findViewById<ImageButton>(R.id.btn_switch_camera).setOnClickListener {
            switchCamera()
        }
    }

    private fun switchCamera() {
        Log.d("KidGuardCamera", "Switching camera triggered")
        Toast.makeText(this@CameraActivity, "Switching camera...", Toast.LENGTH_SHORT).show()
    }
}
