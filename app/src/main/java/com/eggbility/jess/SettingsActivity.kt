package com.eggbility.jess

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.widget.Button
import android.widget.EditText
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.switchmaterial.SwitchMaterial
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream

class SettingsActivity : AppCompatActivity() {

    private lateinit var etName: EditText
    private lateinit var etKey: EditText
    private lateinit var etModel: EditText
    private lateinit var etWakePhrase: EditText
    private lateinit var swWake: SwitchMaterial
    private lateinit var rgMode: RadioGroup
    private lateinit var rgSens: RadioGroup
    private lateinit var tvPicStatus: TextView
    private lateinit var tvPermMic: TextView
    private lateinit var tvPermAccess: TextView
    private lateinit var tvPermOverlay: TextView
    private lateinit var tvPermBattery: TextView
    private lateinit var tvPermNotif: TextView
    private lateinit var tvWakeStatus: TextView
    private lateinit var btnFreeModels: Button

    private val pickImage = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) saveBubblePicture(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Prefs.init(applicationContext)
        setContentView(R.layout.activity_settings)

        etName = findViewById(R.id.etName)
        etKey = findViewById(R.id.etKey)
        etModel = findViewById(R.id.etModel)
        etWakePhrase = findViewById(R.id.etWakePhrase)
        swWake = findViewById(R.id.swWake)
        rgMode = findViewById(R.id.rgMode)
        rgSens = findViewById(R.id.rgSens)
        tvPicStatus = findViewById(R.id.tvPicStatus)
        tvPermMic = findViewById(R.id.tvPermMic)
        tvPermAccess = findViewById(R.id.tvPermAccess)
        tvPermOverlay = findViewById(R.id.tvPermOverlay)
        tvPermBattery = findViewById(R.id.tvPermBattery)
        tvPermNotif = findViewById(R.id.tvPermNotif)
        tvWakeStatus = findViewById(R.id.tvWakeStatus)
        btnFreeModels = findViewById(R.id.btnFreeModels)

        // Never show the key in clear text by default.
        etKey.inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD

        loadFields()

        findViewById<Button>(R.id.btnSave).setOnClickListener { save() }
        findViewById<Button>(R.id.btnGetKey).setOnClickListener { openUrl("https://openrouter.ai/keys") }
        btnFreeModels.setOnClickListener { loadFreeModels() }
        findViewById<Button>(R.id.btnPickPic).setOnClickListener {
            pickImage.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }
        findViewById<Button>(R.id.btnResetPic).setOnClickListener { resetBubblePicture() }

        findViewById<Button>(R.id.btnPermMic).setOnClickListener {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 21)
        }
        findViewById<Button>(R.id.btnPermAccess).setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open Accessibility settings.", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btnPermOverlay).setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                Toast.makeText(this, "Could not open this setting.", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.btnPermBattery).setOnClickListener {
            try {
                startActivity(
                    Intent(
                        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:$packageName")
                    )
                )
            } catch (e: Exception) {
                try {
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (e2: Exception) {
                    Toast.makeText(this, "Could not open battery settings.", Toast.LENGTH_SHORT).show()
                }
            }
        }
        findViewById<Button>(R.id.btnPermNotif).setOnClickListener {
            if (Build.VERSION.SDK_INT >= 33) {
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 22)
            } else {
                Toast.makeText(this, "Notifications are already allowed.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun loadFields() {
        etName.setText(Prefs.assistantName)
        etKey.setText(Prefs.apiKey)
        etModel.setText(Prefs.model)
        etWakePhrase.setText(Prefs.wakePhrase)
        swWake.isChecked = Prefs.wakeEnabled
        rgMode.check(if (Prefs.mode == "background") R.id.rbBackground else R.id.rbWatch)
        rgSens.check(
            when (Prefs.wakeSensitivity) {
                0 -> R.id.rbSensLow
                2 -> R.id.rbSensHigh
                else -> R.id.rbSensMed
            }
        )
        tvPicStatus.text = if (File(filesDir, "bubble.png").exists()) {
            "Picture: custom picture from gallery"
        } else {
            "Picture: default app icon"
        }
    }

    private fun save() {
        Prefs.assistantName = etName.text.toString()
        Prefs.apiKey = etKey.text.toString()
        Prefs.model = etModel.text.toString()
        Prefs.wakePhrase = etWakePhrase.text.toString()
        Prefs.wakeEnabled = swWake.isChecked
        Prefs.mode = if (rgMode.checkedRadioButtonId == R.id.rbBackground) "background" else "watch"
        Prefs.wakeSensitivity = when (rgSens.checkedRadioButtonId) {
            R.id.rbSensLow -> 0
            R.id.rbSensHigh -> 2
            else -> 1
        }
        etName.setText(Prefs.assistantName)
        etModel.setText(Prefs.model)
        etWakePhrase.setText(Prefs.wakePhrase)
        Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        if (Prefs.wakeEnabled && !hasMic()) {
            Toast.makeText(this, "Wake phrase also needs microphone permission.", Toast.LENGTH_LONG).show()
        }
        try {
            JessService.restart(applicationContext)
        } catch (e: Exception) {
        }
        refreshStatus()
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "Open $url in your browser.", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadFreeModels() {
        btnFreeModels.isEnabled = false
        btnFreeModels.text = "Loading free models..."
        lifecycleScope.launch {
            val models = OpenRouter.freeModels()
            btnFreeModels.isEnabled = true
            btnFreeModels.text = "Load free models"
            if (models.isEmpty()) {
                Toast.makeText(this@SettingsActivity, "Could not load the free model list. Check your internet.", Toast.LENGTH_LONG).show()
                return@launch
            }
            AlertDialog.Builder(this@SettingsActivity)
                .setTitle("Pick a free model")
                .setItems(models.toTypedArray()) { _, which ->
                    etModel.setText(models[which])
                    Toast.makeText(this@SettingsActivity, "Model selected. Tap Save settings.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    private fun saveBubblePicture(uri: Uri) {
        try {
            val dest = File(filesDir, "bubble.png")
            contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(dest).use { out -> input.copyTo(out) }
            } ?: run {
                Toast.makeText(this, "Could not read that picture.", Toast.LENGTH_SHORT).show()
                return
            }
            tvPicStatus.text = "Picture: custom picture from gallery"
            Toast.makeText(this, "Bubble picture saved.", Toast.LENGTH_SHORT).show()
            JessService.instance?.refreshBubble()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not save the picture.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun resetBubblePicture() {
        try {
            File(filesDir, "bubble.png").delete()
        } catch (e: Exception) {
        }
        tvPicStatus.text = "Picture: default app icon"
        Toast.makeText(this, "Bubble picture reset.", Toast.LENGTH_SHORT).show()
        JessService.instance?.refreshBubble()
    }

    private fun hasMic(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun isAccessibilityEnabled(): Boolean {
        val expected = ComponentName(this, JessAccessibilityService::class.java).flattenToString()
        val enabled = try {
            Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        } catch (e: Exception) {
            null
        } ?: return false
        return enabled.split(':').any {
            it.equals(expected, ignoreCase = true) ||
                it.equals("$packageName/com.eggbility.jess.JessAccessibilityService", ignoreCase = true)
        }
    }

    private fun refreshStatus() {
        val on = "ON"
        val off = "OFF"
        tvPermMic.text = "Microphone: ${if (hasMic()) on else off}"
        tvPermAccess.text = "Accessibility: ${if (isAccessibilityEnabled() || JessAccessibilityService.isConnected()) on else off}"
        val overlay = try {
            Settings.canDrawOverlays(this)
        } catch (e: Exception) {
            false
        }
        tvPermOverlay.text = "Display over other apps (bubble): ${if (overlay) on else off}"
        val battery = try {
            (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
        } catch (e: Exception) {
            false
        }
        tvPermBattery.text = "Battery unrestricted: ${if (battery) on else off}"
        val notif = try {
            NotificationManagerCompat.from(this).areNotificationsEnabled()
        } catch (e: Exception) {
            false
        }
        tvPermNotif.text = "Notifications: ${if (notif) on else off}"

        val phrase = Prefs.wakePhrase
        tvWakeStatus.text = when {
            !Prefs.wakeEnabled -> "Wake phrase: OFF (turn on the switch above and tap Save settings)"
            !hasMic() -> "Wake phrase: ON but waiting for microphone permission"
            JessService.running -> "Wake phrase: ON, listening for \"$phrase\" in the background"
            else -> "Wake phrase: ON, service starting... (reopen this screen to check)"
        }
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // Restart the service so the microphone type is applied when access is newly granted.
        try {
            if (Prefs.wakeEnabled) JessService.restart(applicationContext)
        } catch (e: Exception) {
        }
        refreshStatus()
    }
}
