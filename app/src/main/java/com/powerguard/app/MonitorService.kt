package com.powerguard.app
import android.app.*
import android.content.Intent
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import java.net.InetSocketAddress
import java.net.Socket
import java.net.InetAddress
import java.util.concurrent.Executors

class MonitorService : Service() {
 companion object { const val ACTION_START="com.powerguard.START"; const val ACTION_MUTE="com.powerguard.MUTE"; const val ACTION_TEST="com.powerguard.TEST"; private const val CHANNEL="powerguard_monitor"; private const val NOTIFICATION_ID=41 }
 private val executor=Executors.newSingleThreadExecutor()
 private val handler=Handler(Looper.getMainLooper())
 private val failureCounts=IntArray(3)
 private val isDown=BooleanArray(3)
 private var alarmActive=false
 private var muted=false
 private var tone:ToneGenerator?=null
 private var monitoring=false
 private var toneStep=0
 private val alarmLoop=object:Runnable {
  override fun run() {
   if(!alarmActive || muted) return
   val style=getSharedPreferences("powerguard",MODE_PRIVATE).getInt("siren",0)
   try { when(style) {
    0->{tone?.startTone(if(toneStep%2==0) ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD else ToneGenerator.TONE_SUP_ERROR,650);handler.postDelayed(this,700)}
    1->{tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK,1800);handler.postDelayed(this,1900)}
    2->{tone?.startTone(if(toneStep%2==0) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_SUP_ERROR,220);handler.postDelayed(this,300)}
    3->{tone?.startTone(if(toneStep%2==0) ToneGenerator.TONE_CDMA_ABBR_ALERT else ToneGenerator.TONE_CDMA_ALERT_CALL_GUARD,320);handler.postDelayed(this,380)}
    else->{tone?.startTone(ToneGenerator.TONE_PROP_ACK,650);handler.postDelayed(this,900)}
   } } catch(_:Exception) { handler.postDelayed(this,1000) }
   toneStep++
  }
 }
 private val checkTask=object:Runnable {
  override fun run() {
   val prefs=getSharedPreferences("powerguard",MODE_PRIVATE)
   val targets=(0..2).filter { prefs.getBoolean("ip_enabled_${it}",it==0) }.mapNotNull { i ->
    prefs.getString("ip_${i}",if(i==0) prefs.getString("host","") else null)?.trim()?.takeIf { it.isNotEmpty() }?.let { Pair(i,it) }
   }
   val port=prefs.getInt("port",80)
   executor.execute {
    val results=targets.map { Pair(it.first,Pair(it.second,checkDevice(it.second,port))) }
    handler.post {
     if(results.isEmpty()) updateNotification("No devices selected") else {
      val failed=mutableListOf<String>(); val recovered=mutableListOf<String>()
      for((index,result) in results) {
       val(host,ok)=result
       val deviceName=prefs.getString("name_${index}","Device ${index+1}") ?: "Device ${index+1}"
       if(ok) { if(isDown[index]) { recovered.add("$deviceName ($host)"); logEvent("$deviceName ($host) is BACK ONLINE") }; isDown[index]=false; failureCounts[index]=0 }
       else { failureCounts[index]++; if(failureCounts[index]==3) { failed.add("$deviceName ($host)"); isDown[index]=true; logEvent("$deviceName ($host) is DOWN — 3 checks failed") } }
      }
      val anyFailed=results.any { !it.second.second && failureCounts[it.first]>=3 }
      val allHealthy=results.all { it.second.second }
      if(failed.isNotEmpty()) { sendEvent("Device unreachable: ${failed.joinToString()}"); logEvent("SIREN TRIGGERED — ${failed.joinToString()}") }
      if(recovered.isNotEmpty()) sendEvent("Connection restored: ${recovered.joinToString()}")
      if(anyFailed) startAlarm()
      if(allHealthy && alarmActive) stopAlarm()
      val summary=results.joinToString { (index,pair) -> val deviceName=prefs.getString("name_${index}","Device ${index+1}") ?: "Device ${index+1}"; "$deviceName: ${if(pair.second) "ONLINE" else "checking (${failureCounts[index]}/3)"}" }
      updateNotification(summary)
     }
     handler.postDelayed(this,5000)
    }
   }
  }
 }
 override fun onCreate() { super.onCreate(); createChannel(); startForeground(NOTIFICATION_ID,notification("Starting monitor")) }
 override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
  when(intent?.action) {
   ACTION_MUTE->{muted=true;stopAlarm();sendEvent("Siren muted; monitoring continues");logEvent("SIREN MUTED — monitoring continues")}
   ACTION_START->{monitoring=true;failureCounts.fill(0);isDown.fill(false);muted=false;logEvent("Monitoring started");handler.removeCallbacks(checkTask);handler.post(checkTask)}
   ACTION_TEST->{muted=false;startAlarm();handler.postDelayed({stopAlarm();if(!monitoring)stopSelf()},5000)}
  }
  return START_STICKY
 }
 private fun checkDevice(host:String,port:Int):Boolean {
  if(host.isBlank()) return false
  try { if(InetAddress.getByName(host).isReachable(1500)) return true } catch(_:Exception) {}
  return try { Socket().use { it.connect(InetSocketAddress(host,port),2000);true } } catch(_:Exception) { false }
 }
 private fun startAlarm() {
  if(alarmActive || muted) return
  alarmActive=true;toneStep=0
  try { tone=ToneGenerator(AudioManager.STREAM_ALARM,100) } catch(_:Exception) { tone=null }
  handler.removeCallbacks(alarmLoop);alarmLoop.run()
 }
 private fun stopAlarm() { alarmActive=false;handler.removeCallbacks(alarmLoop);try { tone?.stopTone();tone?.release() } catch(_:Exception) {};tone=null }
 private fun logEvent(message:String) { val prefs=getSharedPreferences("powerguard",MODE_PRIVATE); val stamp=java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss",java.util.Locale.getDefault()).format(java.util.Date()); val old=prefs.getString("event_log","") ?: ""; val lines=(old.lines().filter { it.isNotBlank() }+ "[$stamp] $message").takeLast(150); prefs.edit().putString("event_log",lines.joinToString("\n")).apply() }
 private fun sendEvent(message:String) { getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis()%100000).toInt(),notification(message)) }
 private fun notification(text:String)=NotificationCompat.Builder(this,CHANNEL).setSmallIcon(android.R.drawable.ic_dialog_alert).setContentTitle("PowerGuard").setContentText(text).setOngoing(true).setPriority(NotificationCompat.PRIORITY_HIGH).build()
 private fun updateNotification(text:String) { getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID,notification(text)) }
 private fun createChannel() { if(Build.VERSION.SDK_INT>=26) { val channel=NotificationChannel(CHANNEL,"PowerGuard monitoring",NotificationManager.IMPORTANCE_HIGH);getSystemService(NotificationManager::class.java).createNotificationChannel(channel) } }
 override fun onDestroy() { handler.removeCallbacksAndMessages(null);stopAlarm();executor.shutdownNow();super.onDestroy() }
 override fun onBind(intent:Intent?):IBinder?=null
}