package com.powerguard.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
    private val prefs by lazy { getSharedPreferences("powerguard", MODE_PRIVATE) }
    private lateinit var host: EditText
    private lateinit var port: EditText
    private lateinit var status: TextView
    private lateinit var sirenPicker: Spinner

    private val sirenNames = arrayOf(
        "Classic rising/falling siren",
        "Emergency alert (long blast)",
        "Rapid pulsing alarm",
        "Fast alternating warble",
        "Bell-style alarm"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 10)
        }
        val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 40, 32, 24) }
        layout.addView(TextView(this).apply { text = "PowerGuard"; textSize = 28f })
        layout.addView(TextView(this).apply { text = "Device IP address or hostname"; textSize = 16f; setPadding(0, 28, 0, 8) })
        host = EditText(this).apply { hint = "Example: 192.168.1.100"; setSingleLine(); setText(prefs.getString("host", "")) }
        layout.addView(host)
        layout.addView(TextView(this).apply { text = "TCP port (device service port)"; setPadding(0, 16, 0, 8) })
        port = EditText(this).apply { hint = "Example: 80"; inputType = InputType.TYPE_CLASS_NUMBER; setSingleLine(); setText(prefs.getInt("port", 80).toString()) }
        layout.addView(port)

        layout.addView(TextView(this).apply { text = "Siren tone"; textSize = 16f; setPadding(0, 24, 0, 8) })
        sirenPicker = Spinner(this)
        sirenPicker.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, sirenNames)
        sirenPicker.setSelection(prefs.getInt("siren", 0).coerceIn(sirenNames.indices))
        sirenPicker.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: android.view.View?, position: Int, id: Long) {
                prefs.edit().putInt("siren", position).apply()
            }
        }
        layout.addView(sirenPicker, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        layout.addView(Button(this).apply {
            text = "TEST SELECTED SIREN"
            setOnClickListener {
                prefs.edit().putInt("siren", sirenPicker.selectedItemPosition).apply()
                val testIntent = Intent(this@MainActivity, MonitorService::class.java).setAction(MonitorService.ACTION_TEST)
                if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(this@MainActivity, testIntent) else startService(testIntent)
            }
        })

        layout.addView(Button(this).apply { text = "START MONITORING"; setOnClickListener { startMonitoring() } })
        layout.addView(Button(this).apply { text = "MUTE SIREN"; setOnClickListener { startService(Intent(this@MainActivity, MonitorService::class.java).setAction(MonitorService.ACTION_MUTE)) } })
        layout.addView(Button(this).apply { text = "STOP MONITORING"; setOnClickListener { stopService(Intent(this@MainActivity, MonitorService::class.java)); prefs.edit().putBoolean("running", false).apply(); status.text = "Monitoring stopped" } })
        status = TextView(this).apply { textSize = 16f; setPadding(0, 24, 0, 0); text = if (prefs.getBoolean("running", false)) "Monitoring was previously enabled. Tap START to resume." else "Not monitoring" }
        layout.addView(status)
        layout.addView(TextView(this).apply {
            text = "Checks every 5 seconds. Alarm starts after 3 consecutive failed checks. Select a tone and use TEST SELECTED SIREN to hear it. Loudness depends on your phone's alarm volume and sound settings."
            textSize = 13f; setPadding(0, 24, 0, 0)
        })
        setContentView(ScrollView(this).apply { addView(layout) })
    }

    private fun startMonitoring() {
        val address = host.text.toString().trim()
        val p = port.text.toString().toIntOrNull()
        if (address.isBlank() || p == null || p !in 1..65535) {
            Toast.makeText(this, "Enter a valid host and port", Toast.LENGTH_LONG).show()
            return
        }
        prefs.edit().putString("host", address).putInt("port", p).putInt("siren", sirenPicker.selectedItemPosition).putBoolean("running", true).apply()
        val intent = Intent(this, MonitorService::class.java).setAction(MonitorService.ACTION_START)
        if (Build.VERSION.SDK_INT >= 26) ContextCompat.startForegroundService(this, intent) else startService(intent)
        status.text = "Monitoring $address:$p"
        Toast.makeText(this, "PowerGuard monitoring started", Toast.LENGTH_SHORT).show()
    }
}
