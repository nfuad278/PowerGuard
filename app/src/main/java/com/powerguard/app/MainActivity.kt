package com.powerguard.app
import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {
 private val prefs by lazy { getSharedPreferences("powerguard", MODE_PRIVATE) }
 private val hosts = mutableListOf<EditText>()
 private val deviceNames = mutableListOf<EditText>()
 private lateinit var logView: TextView
 private val enabled = mutableListOf<CheckBox>()
 private lateinit var port: EditText
 private lateinit var status: TextView
 private lateinit var sirenPicker: Spinner
 private val sirenNames = arrayOf("Classic rising/falling siren","Emergency alert (long blast)","Rapid pulsing alarm","Fast alternating warble","Bell-style alarm")
 override fun onCreate(savedInstanceState: Bundle?) {
  super.onCreate(savedInstanceState)
  if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) ActivityCompat.requestPermissions(this,arrayOf(Manifest.permission.POST_NOTIFICATIONS),10)
  val layout=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(32,40,32,24) }
  layout.addView(TextView(this).apply { text="PowerGuard"; textSize=28f })
  layout.addView(TextView(this).apply { text="IP addresses / hostnames to monitor (select 1–3)"; textSize=16f; setPadding(0,24,0,8) })
  val oldHost=prefs.getString("host","") ?: ""
  for(i in 0..2) {
   val row=LinearLayout(this).apply { orientation=LinearLayout.VERTICAL; setPadding(0,8,0,8) }
   val check=CheckBox(this).apply { text="Monitor device ${i+1}"; isChecked=prefs.getBoolean("ip_enabled_${i}",i==0) }
   val name=EditText(this).apply { hint="Device name ${i+1} (e.g. Main Power System)"; setSingleLine(); setText(prefs.getString("name_${i}","Device ${i+1}")) }
   val field=EditText(this).apply { hint="IP / hostname ${i+1} (e.g. 192.168.1.100)"; setSingleLine(); setText(prefs.getString("ip_${i}",if(i==0) oldHost else "")) }
   enabled.add(check); deviceNames.add(name); hosts.add(field); row.addView(check); row.addView(name); row.addView(field); layout.addView(row)
  }
  layout.addView(TextView(this).apply { text="TCP port used by the devices"; setPadding(0,12,0,8) })
  port=EditText(this).apply { hint="Example: 80"; inputType=InputType.TYPE_CLASS_NUMBER; setSingleLine(); setText(prefs.getInt("port",80).toString()) }; layout.addView(port)
  layout.addView(TextView(this).apply { text="Siren tone"; textSize=16f; setPadding(0,24,0,8) })
  sirenPicker=Spinner(this); sirenPicker.adapter=ArrayAdapter(this,android.R.layout.simple_spinner_dropdown_item,sirenNames)
  sirenPicker.setSelection(prefs.getInt("siren",0).coerceIn(sirenNames.indices))
  sirenPicker.onItemSelectedListener=object:AdapterView.OnItemSelectedListener {
   override fun onNothingSelected(parent:AdapterView<*>?) {}
   override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long) { prefs.edit().putInt("siren",position).apply() }
  }
  layout.addView(sirenPicker,ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT))
  layout.addView(Button(this).apply { text="TEST SELECTED SIREN"; setOnClickListener {
   prefs.edit().putInt("siren",sirenPicker.selectedItemPosition).apply()
   val i=Intent(this@MainActivity,MonitorService::class.java).setAction(MonitorService.ACTION_TEST)
   if(Build.VERSION.SDK_INT>=26) ContextCompat.startForegroundService(this@MainActivity,i) else startService(i)
  } })
  layout.addView(Button(this).apply { text="START MONITORING"; setOnClickListener { startMonitoring() } })
  layout.addView(Button(this).apply { text="MUTE SIREN"; setOnClickListener { startService(Intent(this@MainActivity,MonitorService::class.java).setAction(MonitorService.ACTION_MUTE)) } })
  layout.addView(Button(this).apply { text="STOP MONITORING"; setOnClickListener { stopService(Intent(this@MainActivity,MonitorService::class.java)); prefs.edit().putBoolean("running",false).apply(); status.text="Monitoring stopped" } })
  status=TextView(this).apply { textSize=16f; setPadding(0,24,0,0); text=if(prefs.getBoolean("running",false)) "Monitoring was previously enabled. Tap START to resume." else "Not monitoring" }; layout.addView(status)
  layout.addView(TextView(this).apply { text="EVENT LOG"; textSize=18f; setPadding(0,24,0,8) })
  layout.addView(Button(this).apply { text="REFRESH LOG"; setOnClickListener { refreshLog() } })
  logView=TextView(this).apply { textSize=13f; setPadding(8,8,8,8); setTextIsSelectable(true) }; layout.addView(ScrollView(this).apply { addView(logView); layoutParams=LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,420) }); refreshLog()
  layout.addView(TextView(this).apply { text="Checks every 5 seconds. If ANY selected device fails 3 consecutive checks, the siren sounds. It stops when ALL selected devices respond again. Mute silences the siren but monitoring continues."; textSize=13f; setPadding(0,24,0,0) })
  setContentView(ScrollView(this).apply { addView(layout) })
 }
 override fun onResume() { super.onResume(); if(::logView.isInitialized) refreshLog() }
 private fun refreshLog() { if(!::logView.isInitialized) return; val entries=prefs.getString("event_log","") ?: ""; logView.text=if(entries.isBlank()) "No events recorded yet." else entries; }
 private fun startMonitoring() {
  val selected=enabled.indices.filter { enabled[it].isChecked }
  if(selected.isEmpty()) { Toast.makeText(this,"Select at least one device to monitor",Toast.LENGTH_LONG).show(); return }
  for(i in selected) if(hosts[i].text.toString().trim().isBlank()) { Toast.makeText(this,"Enter an IP / hostname for device ${i+1}",Toast.LENGTH_LONG).show(); return }
  val p=port.text.toString().toIntOrNull()
  if(p==null || p !in 1..65535) { Toast.makeText(this,"Enter a valid TCP port",Toast.LENGTH_LONG).show(); return }
  val edit=prefs.edit().putInt("port",p).putInt("siren",sirenPicker.selectedItemPosition).putBoolean("running",true)
  for(i in 0..2) { edit.putString("name_${i}",deviceNames[i].text.toString().trim().ifBlank { "Device ${i+1}" }); edit.putString("ip_${i}",hosts[i].text.toString().trim()); edit.putBoolean("ip_enabled_${i}",enabled[i].isChecked) }
  edit.apply()
  val intent=Intent(this,MonitorService::class.java).setAction(MonitorService.ACTION_START)
  if(Build.VERSION.SDK_INT>=26) ContextCompat.startForegroundService(this,intent) else startService(intent)
  status.text="Monitoring ${selected.size} device(s)"; refreshLog(); Toast.makeText(this,"PowerGuard monitoring started",Toast.LENGTH_SHORT).show()
 }
}