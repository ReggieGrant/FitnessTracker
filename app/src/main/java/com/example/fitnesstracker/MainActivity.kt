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
// class 1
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
import androidx.compose.material3.Button
import androidx.compose.ui.Alignment
import androidx.compose.ui.viewinterop.AndroidView
import com.github.mikephil.charting.charts.BarChart
import com.github.mikephil.charting.components.XAxis
import com.github.mikephil.charting.data.BarData
import com.github.mikephil.charting.data.BarDataSet
import com.github.mikephil.charting.data.BarEntry

@SuppressLint("SetTextI18n")
class MainActivity : ComponentActivity(), SensorEventListener {

    // compose state - read by fitnessTrackerScreen(), written from sensor callbacks
    private var motionText by mutableStateOf("Motion: Stationary")
    private var gyroText by mutableStateOf("Rotation(Pitch,Roll,Yaw): 0.00, 0.00, 0.00")
    private var directionText by mutableStateOf("Direction: ")

    // Sensors
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var gyroscope: Sensor? = null
    private var magnetometer: Sensor? = null

    // Sensor fusion - the compass needs the latest reading of both the accelerometer and magnetometer
    private var accelValues = FloatArray(3)
    private var magnetValues = FloatArray(3)

    // baseline - cancels gravity
    private var baseLineX = 0f
    private var baseLineY = 0f
    private var baseLineZ = 9.8f

    // Chart - one barchart view, kept here so setupChart() can reach it
    private lateinit var barChart: BarChart

    // Sample data: 0f makes a visable gap
    private val hourlySteps = floatArrayOf(1000f, 1200f, 0f, 800f)

    companion object {
        // Motion threshold in m/s^2 after the baseline is subtracted
        private const val STATIONARY_THRESHOLD = 2.0f
        private const val WALKING_THRESHOLD = 12.0f
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        initSensors()
        setContent {
            FitnessTrackerTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    FitnessTrackerScreen(
                        motionText = motionText,
                        gyroText = gyroText,
                        directionText = directionText,
                        onRefreshChartClick = { setupChart() },
                        onChartCreated = { chart ->
                            barChart = chart
                            setupChart()
                        }
                    )
                }
            }
        }
    }

    // LISTEN: start when the screen is visible, stop when it's not
    override fun onResume() {
        super.onResume()
        accelerometer?.let {
            sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_NORMAL
            )
        }
        gyroscope?.let {
            sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_NORMAL
            )
        }
        magnetometer?.let {
            sensorManager.registerListener(
                this,
                it,
                SensorManager.SENSOR_DELAY_NORMAL
            )
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    //
    private fun initSensors() {
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        gyroscope = sensorManager.getDefaultSensor(Sensor.TYPE_GYROSCOPE)
        magnetometer = sensorManager.getDefaultSensor(Sensor.TYPE_MAGNETIC_FIELD)
    }

    // Use: android calls this with every new reading from every sensor we listen to
    override fun onSensorChanged(event: SensorEvent) {
        when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> {
                accelValues = event.values.clone()
                handleAccelerometer(accelValues)
            }

            // ---- ASSIGNMENT 1
            // Add 2 more cases here, about 7 lines. Copy the shape of the
            // accelerometer case above: sensor type, arrow, curly braces.
            // Case 1, the gyroscope: send its values to the function that
            //  already builds the Rotation Text (it's name starts with "handle").
            // Case 2, the magnetometer (Sensor.TYPE_MAGNETIC_FIELD): keep a
            //  safe copy of its values in magnetValues, the same way the
            //  accelerometer case does, then call the compass function.
            Sensor.TYPE_GYROSCOPE -> {
                handleGyroscope(event.values)
            }

            Sensor.TYPE_MAGNETIC_FIELD -> {
                magnetValues = event.values.clone()
                updateCompass()
            }
        }
    }

    // required by SensorEventListener
    override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {
    }

    // Remove gravity, combine x, y, z into a single value, then name the motion
    private fun handleAccelerometer(values: FloatArray) {
        val x = values[0] - baseLineX
        val y = values[1] - baseLineY
        val z = values[2] - baseLineZ
        val magnitude = sqrt(x * x + y * y + z * z)
        motionText = "Motion: ${classifyMotion(magnitude)}"

    }

    // when with no value = a chain of if/else statements. the first true branch is executed
    private fun classifyMotion(magnitude: Float): String = when {
        magnitude < STATIONARY_THRESHOLD -> "Stationary"
        magnitude < WALKING_THRESHOLD -> "Walking"
        else -> "Jogging"
    }

    private fun handleGyroscope(values: FloatArray) {
        gyroText =
            "Rotation (Pitch, Roll, Yaw): ${"%.2f".format(values[0])},${"%.2f".format(values[1])},${
                "%.2f".format(values[2])
            }"
    }

    // Sensor fusion - the compass needs the latest reading of both the accelerometer and magnetometer
    private fun updateCompass() {
        val rotationMatrix = FloatArray(9)
        val inclinationMatrix = FloatArray(9)
        if (SensorManager.getRotationMatrix(
                rotationMatrix,
                inclinationMatrix,
                accelValues,
                magnetValues
            )
        ) {
            val orientation = FloatArray(3)
            SensorManager.getOrientation(rotationMatrix, orientation)
            val degrees =
                (Math.toDegrees(orientation[0].toDouble()).toFloat() + 360) % 360 // 0 -360
            directionText = "Direction: ${getDirection(degrees)}"
        }
    }

    private fun getDirection(degrees: Float): String = when {
        degrees < 45 || degrees >= 315 -> "N" // || = or ? = if
        degrees < 135 -> "E"
        degrees < 225 -> "S"
        else -> "W"
    }

    // Build the chart: BarEntry -> BarDataSet -> BarData, then style it.
    private fun setupChart() {
        // layer 1 : one bar entry per hour of the day (x = hour number, y = steps)
        val entries = hourlySteps.mapIndexed { index, value ->
            BarEntry(index.toFloat(), value)
        }
        // layer 2: the series and its style
        val dataSet = BarDataSet(entries, "Steps").apply {
            color = Color.BLUE
            valueTextSize = 10f
        }
        // ----- ASSIGNMENT 2
        // 1 line. Make the numbers above the bars size 10.
        // The data set owns those numbers, so the line goes here.
        // Use the property valueTextSize. It needs a Float.


        // layer 3: hand the data to the chart and redraw it
        barChart.apply {
            // ---- ASSIGNMENT 2
            // 1 line. Show the words Step Count per Hour in the chart's
            // corner. The chart owns that label, so the line goes here.
            // Use the chart's description, then its text. Words need quotes.
            description.text = "Step Count per Hour"

            xAxis.position = XAxis.XAxisPosition.BOTTOM
            xAxis.granularity = 1f
            axisRight.isEnabled = false
            setFitBars(true)
            animateY(800)
            invalidate()
        }


        barChart.data = BarData(dataSet)
        barChart.invalidate()
    }
}


@Composable
fun FitnessTrackerScreen(
    motionText: String,
    gyroText: String,
    directionText: String,
    onRefreshChartClick: () -> Unit,
    onChartCreated: (BarChart) -> Unit
) {
    // One scrolling column to hold all the text.
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp)
    ) {
        Text(text = motionText, fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp))
        Text(text = gyroText, fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp))
        Text(text = directionText, fontSize = 20.sp, modifier = Modifier.padding(bottom = 20.dp))

        // AndroidView puts an ild-style View (the chart) inside compose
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
        Button(
            onClick = onRefreshChartClick,
            modifier = Modifier.align(Alignment.CenterHorizontally)
        ) {
            Text("Refresh Chart")
        }
    }
}


