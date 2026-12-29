package com.example.fitnesstracker

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.fitnesstracker.ui.theme.FitnessTrackerTheme
// Class 1
import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.style.TextMotion
import kotlin.math.sqrt
// Class 2
import android.graphics.Color
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.ui.Alignment
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry
// Class 3
import android.Manifest
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

@SuppressLint("SetTextI18n")
class MainActivity : ComponentActivity(), SensorEventListener {

    // compose state - read by fitnesstrackerscreen(), written from sensor callbacks
    private var motionText by mutableStateOf("Motion: Stationary")
    private var gyroText by mutableStateOf("Rotation (Pitch, Roll, Yaw): 0.00, 0.00, 0.00")
    private var directionText by mutableStateOf("Direction:")

    // Sensors
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null
    private var magnetometer: Sensor? = null

    // Sensor fusion - the compass needs the latest reading of both sensors
    private var accelValues = FloatArray(3)
    private var magnetValues = FloatArray(3)

    // baseline - cancels gravity
    private var baselineX = 0f
    private var baselineY = 0f
    private var baselineZ = 9.8f

    // Chart - one barchart view, kept here so setupChart() can reach it
    private lateinit var barChart: BarChart
    // Sample data: 0f makes a visible gap
    private val hourlySteps = floatArrayOf(1000f, 1200f, 0f, 800f)

    // -- Step counter -- usually null on the emulator. Demo Mode covers for it.
    private var stepCounterSensor: Sensor? = null
    private var sessionStepCount = 0
    private var initialStepCount = -1

    // -- Health texts shown on screen
    private var stepCountText by mutableStateOf("Steps: 0")
    private var caloriesText by mutableStateOf("Calories: 0.0 kcal")
    private var distanceText by mutableStateOf("Distance: 0.00 km")

    // -- Demo Mode -- an on/off switch the button reads, and a timer on the main thread
    private var isDemoMode by mutableStateOf(false)
    private val demoHandler = Handler(Looper.getMainLooper())

    companion object {
        // Motion threshold in m/s^2 after the baseline is subtracted
        private const val STATIONARY_THRESHOLD = 2.0f
        private const val WALKING_THRESHOLD = 12.0f

        // Health numbers for an average adult. Assignment 3 uses both.
        private const val CALORIES_PER_STEP = 0.04f
        private const val STRIDE_LENGTH_M = 0.762f
        // ID number for our permission request
        private const val ACTIVITY_PERMISSION_CODE = 100

    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initSensors()
        requestActivityPermission()
        setContent {
            FitnessTrackerTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FitnessTrackerScreen(
                        motionText = motionText,
                        gyroText = gyroText,
                        directionText = directionText,
                        onRefreshChartClick = { setUpChart() },
                        onChartCreated = { chart ->
                            barChart = chart
                            setUpChart()
                        },
                        stepCountText = stepCountText,
                        caloriesText = caloriesText,
                        distanceText = distanceText,
                        isDemoMode = isDemoMode,
                        onDemoModeClick = { toggleDemoMode() }
                    )
                }
            }
        }
    }

    // LISTEN: start when the screen is visible, stop when its not
    override fun onResume() {
        super.onResume()
        accelerometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)}
        gyroscope?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)}
        magnetometer?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL)}
        stepCounterSensor?.let { sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
        demoHandler.removeCallbacks(demoRunnable)
        isDemoMode = false
    }

    // FIND: ask android's sensor desk for each sensor
    private fun initSensors() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
        stepCounterSensor = sensorManager.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
    }

    // Android 10+ needs the user's yes before the step counter sends anything
    private fun requestActivityPermission() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACTIVITY_RECOGNITION) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACTIVITY_RECOGNITION), ACTIVITY_PERMISSION_CODE)
        }
    }

    // Use: android calls this with every new reading from every sensor we listen to
    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                accelValues = event.values.clone()
                handleAccelerometer(event.values)
            }
            Sensor.TYPE_GYROSCOPE -> {
                handleGyroscope(event.values)
            }
            Sensor.TYPE_MAGNETIC_FIELD -> {
                magnetValues = event.values.clone()
                updateCompass()
            }
            Sensor.TYPE_STEP_COUNTER -> {
                handleStepCounter(event.values[0].toInt())
            }
        }
    }

    // required by SensorEventListener
    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {

    }

    // Remove gravity, combine x,y,z into on number, then name the motion
    private fun handleAccelerometer(values: FloatArray) {
        val x = values[0] - baselineX
        val y = values[1] - baselineY
        val z = values[2] - baselineZ
        val magnitude = sqrt(x * x + y * y + z * z)
        motionText = "Motion: ${classifyMotion(magnitude)}"
    }

    //when with no value = a chain of if/else if. the first true line wins
    private fun classifyMotion(magnitude: Float): String = when {
        magnitude < STATIONARY_THRESHOLD -> "Stationary" // < 2.0 = still
        magnitude < WALKING_THRESHOLD -> "Walking"       // 2.0 - 12.0
        else -> "Jogging"
    }

    // Rotation speed in radians per second. %.2f = always 2 decimals
    private fun handleGyroscope(values: FloatArray) {
        gyroText = "Rotation (Pitch, Roll, Yaw): ${"%.2f".format(values[0])},${"%.2f".format(values[1])},${"%.2f".format(values[2])}"
    }

    // Sensor fusion: the accelerometer knows which way is down, the magnetometer know north
    private fun updateCompass() {
        val rotationMatrix = FloatArray(9)
        val inclinationMatrix = FloatArray(9)
        if (SensorManager.getRotationMatrix(rotationMatrix, inclinationMatrix, accelValues, magnetValues)){
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotationMatrix, orientation)
            val degrees = (Math.toDegrees(orientation[0].toDouble()).toFloat() + 360) % 360 //0 -360
            directionText = "Direction: ${getDirection(degrees)}"
        }
    }

    private fun getDirection(degrees: Float): String = when {
        degrees < 45 || degrees >= 315 -> "N" // 0-44 and 315-359 // || = or   ? = if
        degrees < 135 -> "E"  // 45- 134
        degrees < 225 -> "S"  // 135- 224
        else -> "W"           // 225-314
    }

    // Build the chart: BarEntry -> BarDataSet -> BarData, then style it.
    private fun setUpChart() {
        // Layer 1: one bar entry per hour (x = hour number, y = steps)
        val entries = hourlySteps.mapIndexed { index, value ->
            BarEntry(index.toFloat(), value)
        }
        // Layer 2: the series and its style
        val dataSet = BarDataSet(entries, "Steps").apply {
            color = Color.BLUE
            valueTextSize = 10f
        }
        // ---- ASSIGNMENT 2
        // 1 line. Make the numbers above the bars size 10.
        // The data set owns those numbers, so the line goes here.
        // Use the property valueTextSize. It needs a Float.

        // Layer 3: hand the data to the chart and redraw it
        barChart.apply {
            data = BarData(dataSet)
            description.text = "Step Count per Hour"
            // ---- ASSIGNMENT 2
            // 1 line. Show the words Step Count per Hour in the chart's
            // corner. The chart owns that label, so the line goes here.
            // Use the chart's description, then its text. Words need quotes.

            xAxis.position = XAxis.XAxisPosition.BOTTOM
            xAxis.granularity = 1f
            axisRight.isEnabled = false
            setFitBars(true)
            animateY(800)
            invalidate()
        }
    }

    // First reading = starting point. Session steps = now minus the starting point.
    private fun handleStepCounter(totalSteps: Int) {
        if (initialStepCount == -1) {
            initialStepCount = totalSteps
        }
        sessionStepCount = totalSteps - initialStepCount
        updateHealthMetrics()
        updateChartWithSteps()
    }

    // Rebuild the three health texts. Compose redraws them.
    private fun updateHealthMetrics() {
        stepCountText = "Steps: $sessionStepCount"
        caloriesText = "Calories: ${"%.1f".format(calculateCalories(sessionStepCount))} kcal"
        distanceText = "Distance: ${"%.2f".format(calculateDistance(sessionStepCount))} km"
    }

    // ---- ASSIGNMENT 3 ------------------------------------------------
    // Replace the 0f at the end of both lines below. 1 change each.
    // calculateCalories: the calories for this many steps.
    //   Use CALORIES_PER_STEP (kcal for ONE step).
    // calculateDistance: the distance in KILOMETRES for this many steps.
    //   Use STRIDE_LENGTH_M (metres for ONE step). The screen says km,
    //   and 1 km = 1000 m, so you need one more math step.
    // Check: about 1000 steps = about 40.0 kcal and 0.76 km.
    // See Hour 1: Health Metric Formulas.
    // -------------------------------------------------------------------
    private fun calculateCalories(steps: Int): Float = steps * CALORIES_PER_STEP
    private fun calculateDistance(steps: Int): Float = steps * STRIDE_LENGTH_M / 1000f



    // Spread the session steps over the 4 bars (30, 40, 20, 10 percent), then redraw
    private fun updateChartWithSteps() {
        hourlySteps[0] = sessionStepCount * 0.3f
        hourlySteps[1] = sessionStepCount * 0.4f
        hourlySteps[2] = sessionStepCount * 0.2f
        hourlySteps[3] = sessionStepCount * 0.1f
        if (!::barChart.isInitialized) return
        val entries = hourlySteps.mapIndexed { index, value ->
            BarEntry(index.toFloat(), value)
        }
        val dataSet = BarDataSet(entries, "Steps").apply {
            color = Color.CYAN
            valueTextSize = 10f
        }
        // Redraw with the new data, no animation
        barChart.apply {
            data = BarData(dataSet)
            invalidate()
        }
    }


    // Demo Mode on: start the loop. Off: cancel it.
    private fun toggleDemoMode() {
        isDemoMode = !isDemoMode
        if (isDemoMode) {
            demoHandler.post(demoRunnable)
        } else {
            demoHandler.removeCallbacks(demoRunnable)
        }
    }

    // One Demo Mode tick: fake a walk, turn the compass, add steps, then run again in 500 ms
    private val demoRunnable = object : Runnable {
        private var compassAngle = 0f
        override fun run() {
            if (!isDemoMode) return
            val t = System.currentTimeMillis()
            handleAccelerometer(floatArrayOf(
                (Math.sin(t / 200.0) * 3).toFloat(),
                (Math.cos(t / 300.0) * 2).toFloat(),
                9.8f + (Math.sin(t / 150.0) * 4).toFloat()
            ))
            compassAngle = (compassAngle + 5f) % 360f
            directionText = "Direction: ${getDirection(compassAngle)}"
            sessionStepCount += 2
            updateHealthMetrics()
            updateChartWithSteps()
            demoHandler.postDelayed(this, 500)
        }
    }
}

@Composable
fun FitnessTrackerScreen(
    motionText: String,
    gyroText: String,
    directionText: String,
    onRefreshChartClick: () -> Unit,
    onChartCreated: (BarChart) -> Unit,
    stepCountText: String,
    caloriesText: String,
    distanceText: String,
    isDemoMode: Boolean,
    onDemoModeClick: () -> Unit
) {
    // One scrolling column: Motion, Rotation, Direction
    Column(modifier = Modifier
        .fillMaxSize()
        .verticalScroll(rememberScrollState())
        .padding(24.dp)
    ) {
        Text(text = motionText, fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp))
        Text(text = gyroText, fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp))
        Text(text = directionText, fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp))
        // Health texts: Steps, Calories, Distance
        Text(text = stepCountText, fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))
        Text(text = caloriesText, fontSize = 16.sp, modifier = Modifier.padding(bottom = 8.dp))
        Text(text = distanceText, fontSize = 16.sp, modifier = Modifier.padding(bottom = 20.dp))

        // AndroidView puts an old-style View (the chart) inside compose
        AndroidView(
            factory = { context ->
                val chart = BarChart(context)
                onChartCreated(chart)
                chart
            },
            modifier = Modifier
                .fillMaxWidth()
                .height(280.dp)
                .padding(bottom = 16.dp)
        )
        Button(onClick = onRefreshChartClick, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Refresh Chart")
        }
        // Demo Mode button: color and words come from isDemoMode
        Button(
            onClick = onDemoModeClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = if (isDemoMode) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
            ),
            modifier = Modifier.padding(top = 20.dp).align(Alignment.CenterHorizontally)
        ) {
            Text(if (isDemoMode) "Stop Demo" else "Demo Mode")
        }
    }
}



























