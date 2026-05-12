package com.example.gramaurjaaa

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.database.*
import java.util.*

class MainActivity : AppCompatActivity() {
    private lateinit var statusText: TextView
    private lateinit var timeText: TextView
    private lateinit var zoneSpinner: Spinner
    private lateinit var cropSpinner: Spinner
    private lateinit var acreInput: EditText
    private lateinit var btnOn: Button
    private lateinit var btnOff: Button
    private lateinit var btnCalculate: Button
    private lateinit var timerResultText: TextView

    private var db: DatabaseReference? = null
    private var currentZoneListener: ValueEventListener? = null
    private val zones = arrayOf("Zone A (North)", "Zone B (South)", "Zone C (West)", "Zone D (East)")
    private val CHANNEL_ID = "power_alerts"
    
    // Fallback data for offline mode
    private val localZoneData = mutableMapOf<String, Pair<String, Long>>()
    
    private val handler = Handler(Looper.getMainLooper())
    private val freshnessRunnable = object : Runnable {
        override fun run() {
            updateFreshness()
            handler.postDelayed(this, 10000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Initialize Views
        statusText = findViewById(R.id.statusText)
        timeText = findViewById(R.id.timeText)
        zoneSpinner = findViewById(R.id.zoneSpinner)
        cropSpinner = findViewById(R.id.cropSpinner)
        acreInput = findViewById(R.id.acreInput)
        btnOn = findViewById(R.id.btnOn)
        btnOff = findViewById(R.id.btnOff)
        btnCalculate = findViewById(R.id.btnCalculate)
        timerResultText = findViewById(R.id.timerResultText)

        // Initialize Firebase safely
        try {
            if (FirebaseApp.getApps(this).isNotEmpty()) {
                db = FirebaseDatabase.getInstance().reference.child("zones")
            }
        } catch (e: Exception) {
            db = null
        }

        createNotificationChannel()
        setupSpinners()

        btnOn.setOnClickListener { updatePowerStatus("ON") }
        btnOff.setOnClickListener { updatePowerStatus("OFF") }
        btnCalculate.setOnClickListener { calculatePumpTime() }

        zoneSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(p0: AdapterView<*>?, p1: View?, position: Int, p3: Long) {
                switchZone(zones[position])
            }
            override fun onNothingSelected(p0: AdapterView<*>?) {}
        }

        handler.post(freshnessRunnable)
    }

    private fun setupSpinners() {
        val zoneAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, zones)
        zoneAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        zoneSpinner.adapter = zoneAdapter

        val crops = arrayOf("Rice", "Wheat", "Sugar Cane", "Tomato")
        val cropAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, crops)
        cropAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        cropSpinner.adapter = cropAdapter
    }

    private fun switchZone(zoneName: String) {
        // Clear old listener
        currentZoneListener?.let { db?.child(zoneName)?.removeEventListener(it) }
        
        if (db == null) {
            val local = localZoneData[zoneName] ?: Pair("OFF", System.currentTimeMillis() - 600000)
            updateUI(local.first, local.second)
            return
        }

        currentZoneListener = object : ValueEventListener {
            private var lastStatus: String? = null
            override fun onDataChange(snapshot: DataSnapshot) {
                val status = snapshot.child("status").getValue(String::class.java) ?: "OFF"
                val timestamp = snapshot.child("timestamp").getValue(Long::class.java) ?: 0L
                updateUI(status, timestamp)
                if (lastStatus == "OFF" && status == "ON") { sendPowerAlert(zoneName) }
                lastStatus = status
            }
            override fun onCancelled(error: DatabaseError) {}
        }
        db?.child(zoneName)?.addValueEventListener(currentZoneListener!!)
    }

    private fun updatePowerStatus(status: String) {
        val selectedZone = zoneSpinner.selectedItem.toString()
        val now = System.currentTimeMillis()

        if (db == null) {
            localZoneData[selectedZone] = Pair(status, now)
            updateUI(status, now)
            Toast.makeText(this, "Reported: $status in $selectedZone", Toast.LENGTH_SHORT).show()
        } else {
            val update = mapOf("status" to status, "timestamp" to ServerValue.TIMESTAMP)
            db?.child(selectedZone)?.setValue(update)
        }
    }

    private fun updateUI(status: String, timestamp: Long) {
        if (status == "ON") {
            statusText.text = "⚡ POWER IS ON"
            statusText.setTextColor(ContextCompat.getColor(this, R.color.power_on_green))
        } else {
            statusText.text = "❌ POWER IS OFF"
            statusText.setTextColor(ContextCompat.getColor(this, R.color.power_off_red))
        }
        updateFreshness(timestamp)
    }

    private fun updateFreshness(timestamp: Long? = null) {
        val zone = zoneSpinner.selectedItem?.toString() ?: return
        val time = timestamp ?: localZoneData[zone]?.second ?: 0L
        if (time == 0L) {
            timeText.text = "Updated: Never"
            return
        }
        val diff = System.currentTimeMillis() - time
        val mins = diff / 60000
        timeText.text = if (mins < 1) "Updated: Just now" else "Updated: $mins mins ago"
    }

    private fun calculatePumpTime() {
        val acres = acreInput.text.toString().toDoubleOrNull() ?: run {
            Toast.makeText(this, "Please enter land area (Acres)", Toast.LENGTH_SHORT).show()
            return
        }
        val crop = cropSpinner.selectedItem.toString()
        val rate = when(crop) {
            "Rice" -> 3.0
            "Wheat" -> 1.5
            "Sugar Cane" -> 4.0
            "Tomato" -> 2.0
            else -> 0.75
        }
        val result = rate * acres
        timerResultText.text = "Recommended Run Time: ${String.format("%.1f", result)} Hours"
    }

    private fun sendPowerAlert(zone: String) {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Grama-Urja Alert")
            .setContentText("Power is ON in $zone!")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)

        if (ActivityCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            NotificationManagerCompat.from(this).notify(1, builder.build())
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(CHANNEL_ID, "Alerts", NotificationManager.IMPORTANCE_HIGH)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(freshnessRunnable)
    }
}
