package com.dellonpav.photopavi

import android.Manifest
import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.View
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.Camera
import androidx.camera.core.CameraControl
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import com.dellonpav.photopavi.databinding.ActivityMainBinding
import com.google.android.gms.location.*
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

import android.content.res.Configuration
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import android.view.GestureDetector
import androidx.core.view.GestureDetectorCompat
import java.util.concurrent.TimeUnit

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var fusedLocationClient: FusedLocationProviderClient
    private lateinit var locationCallback: LocationCallback
    private lateinit var sensorManager: SensorManager

    private var imageCapture: ImageCapture? = null
    private var currentDossier: Dossier? = null
    private var currentUserLocation: GpsPoint? = null

    // --- Variáveis para Controle da Câmera ---
    private var camera: Camera? = null
    private var maxZoomRatio = 1.0f
    private var minZoomRatio = 1.0f
    private var currentZoomRatio = 1.0f
    private var cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA

    // --- Estado da Legenda ---
    private var workStatusPrefix = "KM INICIAL"
    private var direction = "CRESCENTE"
    // NOVAS VARIÁVEIS DE ESTADO PARA SERVIÇO
    private var selectedService = "NENHUM"
    private var customServiceText = ""

    // --- Variáveis para a pré-visualização ---
    private var lastPhotoUri: Uri? = null

    private var currentOrientation = Configuration.ORIENTATION_PORTRAIT

    private val requestPermissionsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
            if (permissions.all { it.value }) {
                startCamera()
                startLocationUpdates()
            } else {
                Toast.makeText(this, "Permissões são necessárias para usar o aplicativo.", Toast.LENGTH_LONG).show()
                finish()
            }
        }

    private val openDossierLauncher =
        registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
            uri?.let {
                try {
                    contentResolver.openInputStream(it)?.let { inputStream ->
                        val kmlContent = inputStream.bufferedReader().use { reader -> reader.readText() }
                        val roadData = parseKML(kmlContent)
                        if (roadData.isNotEmpty()) {
                            val roadName = extractRoadName(roadData.first().name)
                            val dossierName = "${roadName}_${System.currentTimeMillis()}"
                            val newDossier = Dossier(dossierName, roadData)
                            saveDossier(newDossier)
                            setActiveDossier(newDossier)
                            Toast.makeText(this, "Dossiê '$roadName' carregado.", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this, "Arquivo KML vazio ou sem marcadores.", Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    Toast.makeText(this, "Erro ao ler o arquivo: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }

    private val sensorEventListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
                val x = event.values[0]
                val y = event.values[1]

                currentOrientation = if (Math.abs(x) > Math.abs(y)) {
                    Configuration.ORIENTATION_LANDSCAPE
                } else {
                    Configuration.ORIENTATION_PORTRAIT
                }

                adjustLiveLegendPosition(currentOrientation)
            }
        }

        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {
            // Não é necessário implementar para esta funcionalidade
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        Toast.makeText(this, "BY DELLON", Toast.LENGTH_LONG).show()

        cameraExecutor = Executors.newSingleThreadExecutor()
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this)
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager

        setupUI()
        requestPermissions()
        loadLastUsedDossier()
        loadAppState()
        createLocationCallback()
    }

    override fun onResume() {
        super.onResume()
        val accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        if (accelerometer != null) {
            sensorManager.registerListener(sensorEventListener, accelerometer, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(sensorEventListener)
    }

    private fun setupUI() {
        binding.hubToggleButton.setOnClickListener { toggleHub() }
        binding.captureButton.setOnClickListener { takePhoto() }
        binding.loadDossierButton.setOnClickListener { openDossierLauncher.launch("*/*") }

        binding.toggleCameraButton.setOnClickListener {
            toggleCamera()
        }

        binding.lastPhotoThumbnail.setOnClickListener {
            lastPhotoUri?.let { uri ->
                showPhotoPreview(uri)
            }
        }

        binding.deletePhotoButton.setOnClickListener {
            deleteLastPhoto()
            hidePhotoPreview()
        }

        val workStatusButtons = listOf(binding.workStatusPanel.btnWorkStatusInitial, binding.workStatusPanel.btnWorkStatusFinal, binding.workStatusPanel.btnWorkStatusKm)
        workStatusButtons.forEach { button ->
            button.setOnClickListener {
                workStatusButtons.forEach { btn -> btn.alpha = 0.6f }
                it.alpha = 1.0f
                workStatusPrefix = when(it.id) {
                    R.id.btnWorkStatusInitial -> "KM INICIAL"
                    R.id.btnWorkStatusFinal -> "KM FINAL"
                    else -> "KM"
                }
                updateLiveLegend()
                saveAppState()
            }
        }

        val directionButtons = listOf(binding.directionPanel.btnDirectionAsc, binding.directionPanel.btnDirectionDesc)
        directionButtons.forEach { button ->
            button.setOnClickListener {
                directionButtons.forEach { btn -> btn.alpha = 0.6f }
                it.alpha = 1.0f
                direction = if (it.id == R.id.btnDirectionAsc) "CRESCENTE" else "DECRESCENTE"
                updateLiveLegend()
                saveAppState()
            }
        }

        setupServicePanel()
    }

    private fun showPhotoPreview(uri: Uri) {
        binding.photoPreviewOverlay.visibility = View.VISIBLE
        binding.photoPreviewImageView.setImageURI(uri)
    }

    private fun hidePhotoPreview() {
        binding.photoPreviewOverlay.visibility = View.GONE
    }

    private fun deleteLastPhoto() {
        lastPhotoUri?.let { uri ->
            try {
                contentResolver.delete(uri, null, null)
                lastPhotoUri = null
                binding.lastPhotoThumbnail.setImageDrawable(null)
                binding.lastPhotoThumbnail.visibility = View.GONE
                Toast.makeText(this, "Foto excluída.", Toast.LENGTH_SHORT).show()
            } catch (e: Exception) {
                Toast.makeText(this, "Falha ao excluir a foto.", Toast.LENGTH_SHORT).show()
            }
        }
    }


    private fun adjustLiveLegendPosition(orientation: Int) {
        val layoutParams = binding.liveLegendOverlay.layoutParams as androidx.constraintlayout.widget.ConstraintLayout.LayoutParams
        val displayMetrics = resources.displayMetrics
        val density = displayMetrics.density

        val marginEnd = (12 * density).toInt()
        val marginBottom = (100 * density).toInt()
        val defaultMargin = (32 * density).toInt()

        if (orientation == Configuration.ORIENTATION_LANDSCAPE) {
            layoutParams.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            layoutParams.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            layoutParams.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            layoutParams.bottomMargin = defaultMargin
            layoutParams.marginEnd = marginBottom
        } else {
            layoutParams.bottomToBottom = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            layoutParams.endToEnd = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.PARENT_ID
            layoutParams.startToStart = androidx.constraintlayout.widget.ConstraintLayout.LayoutParams.UNSET
            layoutParams.bottomMargin = marginBottom
            layoutParams.marginEnd = marginEnd
        }

        binding.liveLegendOverlay.layoutParams = layoutParams
    }


    private fun toggleCamera() {
        cameraSelector = if (cameraSelector == CameraSelector.DEFAULT_BACK_CAMERA) {
            CameraSelector.DEFAULT_FRONT_CAMERA
        } else {
            CameraSelector.DEFAULT_BACK_CAMERA
        }
        startCamera()
    }

    private fun setupServicePanel() {
        val servicePanel = binding.servicePanel
        val activeServiceText: TextView = servicePanel.activeServiceText
        val customServiceInput: EditText = servicePanel.customServiceInput

        val serviceButtons = mapOf(
            servicePanel.btnServiceDrenagem to "LIMPEZA DE DRENAGEM E MEIO FIO",
            servicePanel.btnServiceCanteiro to "LIMPEZA DE CANTEIRO CENTRAL",
            servicePanel.btnServiceRocada to "ROÇADA MANUAL",
            servicePanel.btnServiceAnimais to "SEPULTAMENTO DE ANIMAIS",
            servicePanel.btnServiceTapaBuracos to "TAPA BURACOS EMERGENCIAIS",
            servicePanel.btnServiceSinalizacao1 to "SINALIZAÇÃO FAIXA 1",
            servicePanel.btnServiceSinalizacao2 to "SINALIZAÇÃO FAIXA 2",
            servicePanel.btnServicePneus to "REMOÇÃO DE PNEUS E RESSOLAGENS",
            servicePanel.btnServiceLixo to "COLETA DE LIXO"
        )

        val allServiceButtons = serviceButtons.keys.toList()

        serviceButtons.forEach { (button, serviceName) ->
            button.setOnClickListener {
                selectedService = serviceName
                customServiceText = ""

                customServiceInput.text.clear()
                activeServiceText.text = "Serviço Ativo: $selectedService"
                allServiceButtons.forEach { btn -> btn.alpha = 0.6f }
                button.alpha = 1.0f
                updateLiveLegend()
                saveAppState()
            }
        }

        customServiceInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                customServiceText = s.toString()
                if (customServiceText.isNotBlank()) {
                    selectedService = "NENHUM"
                    activeServiceText.text = "Serviço Ativo: PERSONALIZADO"
                    allServiceButtons.forEach { btn -> btn.alpha = 0.6f }
                } else {
                    activeServiceText.text = "Serviço Ativo: NENHUM"
                }
                updateLiveLegend()
                saveAppState()
            }
        })

        allServiceButtons.forEach { btn -> btn.alpha = 0.6f }
    }


    private fun requestPermissions() {
        requestPermissionsLauncher.launch(REQUIRED_PERMISSIONS)
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(binding.cameraPreview.surfaceProvider) }
            imageCapture = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build()
            try {
                cameraProvider.unbindAll()
                camera = cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageCapture)

                setupPinchToZoom()

            } catch (exc: Exception) {
                Toast.makeText(this, "Falha ao iniciar a câmera.", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupPinchToZoom() {
        camera?.let {
            val cameraControl = it.cameraControl
            val zoomState = it.cameraInfo.zoomState.value

            zoomState?.let { state ->
                minZoomRatio = state.minZoomRatio
                maxZoomRatio = state.maxZoomRatio
                currentZoomRatio = state.zoomRatio
            }

            val scaleGestureDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean {
                    val scaleFactor = detector.scaleFactor
                    val newZoomRatio = currentZoomRatio * scaleFactor
                    currentZoomRatio = newZoomRatio.coerceIn(minZoomRatio, maxZoomRatio)
                    cameraControl.setZoomRatio(currentZoomRatio)
                    return true
                }
            })

            binding.cameraPreview.setOnTouchListener { view, motionEvent ->
                scaleGestureDetector.onTouchEvent(motionEvent)
                true
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun startLocationUpdates() {
        val locationRequest = LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000).build()
        fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper())
    }

    private fun createLocationCallback() {
        locationCallback = object : LocationCallback() {
            override fun onLocationResult(locationResult: LocationResult) {
                locationResult.lastLocation?.let {
                    currentUserLocation = GpsPoint(it.latitude, it.longitude, it.accuracy, it.altitude)
                    updateLiveLegend()
                }
            }
        }
    }

    private fun takePhoto() {
        val imageCapture = imageCapture ?: return
        val legendText = generateLegendText()
        binding.loadingOverlay.visibility = View.VISIBLE

        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                requestPermissionsLauncher.launch(REQUIRED_PERMISSIONS)
                binding.loadingOverlay.visibility = View.GONE
                return
            }
        }

        // CORREÇÃO: Define a rotação da imagem com base na orientação do aparelho
        val rotation = windowManager.defaultDisplay.rotation
        imageCapture.targetRotation = rotation

        imageCapture.takePicture(ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageCapturedCallback() {
            @SuppressLint("UnsafeOptInUsageError")
            override fun onCaptureSuccess(imageProxy: androidx.camera.core.ImageProxy) {
                val buffer = imageProxy.planes[0].buffer
                val bytes = ByteArray(buffer.remaining()).also { buffer.get(it) }
                imageProxy.close()

                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                val stampedBitmap = stampBitmapWithLegend(bitmap, legendText)

                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, "PhotoPavi_${System.currentTimeMillis()}.jpg")
                    put(MediaStore.MediaColumns.MIME_TYPE, "image/jpeg")
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/PhotoPavi")
                    }
                }

                try {
                    contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.let { uri ->
                        contentResolver.openOutputStream(uri)?.use {
                            stampedBitmap.compress(Bitmap.CompressFormat.JPEG, 95, it)
                        }

                        lastPhotoUri = uri
                        runOnUiThread {
                            binding.lastPhotoThumbnail.setImageURI(lastPhotoUri)
                            binding.lastPhotoThumbnail.visibility = View.VISIBLE
                        }
                        Toast.makeText(baseContext, "Foto salva na galeria!", Toast.LENGTH_SHORT).show()
                    }
                } catch (e: Exception) {
                    runOnUiThread { Toast.makeText(baseContext, "Falha ao salvar a foto.", Toast.LENGTH_SHORT).show() }
                } finally {
                    runOnUiThread { binding.loadingOverlay.visibility = View.GONE }
                }
            }
            override fun onError(e: ImageCaptureException) {
                runOnUiThread {
                    Toast.makeText(baseContext, "Erro ao capturar foto: ${e.message}", Toast.LENGTH_SHORT).show()
                    binding.loadingOverlay.visibility = View.GONE
                }
            }
        })
    }

    private fun stampBitmapWithLegend(src: Bitmap, legendLines: List<String>): Bitmap {
        val result = Bitmap.createBitmap(src.width, src.height, src.config)
        val canvas = Canvas(result).apply { drawBitmap(src, 0f, 0f, null) }
        val shorterSide = minOf(src.width, src.height)
        val fontSize = shorterSide / 35f
        val padding = fontSize * 1.5f
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = fontSize
            textAlign = Paint.Align.RIGHT
            typeface = android.graphics.Typeface.create("monospace", android.graphics.Typeface.BOLD)
        }
        val strokePaint = Paint(textPaint).apply { style = Paint.Style.STROKE; strokeWidth = fontSize / 5f; color = Color.BLACK }

        legendLines.reversed().forEachIndexed { index, line ->
            val x = canvas.width - padding
            val y = canvas.height - (padding + (index * (fontSize + 10)))
            canvas.drawText(line, x, y, strokePaint)
            canvas.drawText(line, x, y, textPaint)
        }
        return result
    }

    private fun toggleHub() {
        binding.hubPanel.visibility = if (binding.hubPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun setActiveDossier(dossier: Dossier) {
        currentDossier = dossier
        saveLastUsedDossierName(dossier.name)
        val roadName = extractRoadName(dossier.roadData.first().name) ?: "Desconhecida"
        binding.kmlStatusText.text = "[ATIVO] $roadName"
        binding.kmlStatusText.setTextColor(ContextCompat.getColor(this, android.R.color.holo_green_light))
        updateLiveLegend()
    }

    private fun generateLegendText(): List<String> {
        val date = Date()
        val dateFormat = SimpleDateFormat("dd MMM yyyy HH:mm:ss", Locale("pt", "BR"))
        val formattedDate = dateFormat.format(date)
        val activeService = if (customServiceText.isNotBlank()) customServiceText else selectedService
        val dossier = currentDossier
        val location = currentUserLocation
        val roadName = dossier?.roadData?.firstOrNull()?.name?.let { extractRoadName(it) } ?: "Rodovia"
        val kmMarker = if (dossier != null && location != null) {
            PositionalInferenceEngine.findKilometerMarker(location, dossier.roadData, workStatusPrefix, direction, roadName)
        } else {
            "Aguardando GPS e Dossiê..."
        }
        return listOf(
            "Lat: ${location?.latitude?.format(6) ?: "N/A"}",
            "Lon: ${location?.longitude?.format(6) ?: "N/A"}",
            "Alt: ${location?.altitude?.format(2)?.let { it + "m" } ?: "N/A"}",
            formattedDate,
            kmMarker,
            activeService.uppercase()
        )
    }

    private fun updateLiveLegend() {
        val legendLines = generateLegendText()
        binding.liveLegendOverlay.text = legendLines.joinToString("\n")
        binding.gpsStatusText.text = if (currentUserLocation != null) "[SINAL OK]" else "[BUSCANDO SINAL...]"
        binding.gpsStatusText.setTextColor(ContextCompat.getColor(this, if(currentUserLocation != null) android.R.color.holo_green_light else android.R.color.holo_orange_light))
        binding.gpsAccuracyText.text = currentUserLocation?.let { "(±${it.accuracy?.toDouble()?.format(1)}m)" } ?: ""
        binding.markerStatusText.text = legendLines.getOrNull(4) ?: "N/A"
    }

    private val gson = Gson()
    private val prefs by lazy { getSharedPreferences("DossierPrefs", Context.MODE_PRIVATE) }

    private fun saveDossier(dossier: Dossier) {
        val allDossiers = getAllDossiers().toMutableMap().apply { this[dossier.name] = dossier }
        prefs.edit().putString("dossiers_json", gson.toJson(allDossiers)).apply()
    }

    private fun getDossier(name: String): Dossier? = getAllDossiers()[name]

    private fun getAllDossiers(): Map<String, Dossier> {
        val jsonString = prefs.getString("dossiers_json", null) ?: return emptyMap()
        val type = object : TypeToken<Map<String, Dossier>>() {}.type
        return gson.fromJson(jsonString, type)
    }

    private fun saveLastUsedDossierName(name: String) {
        prefs.edit().putString("last_dossier_name", name).apply()
    }

    private fun loadLastUsedDossier() {
        prefs.getString("last_dossier_name", null)?.let { name ->
            getDossier(name)?.let { setActiveDossier(it) }
                ?: run { binding.kmlStatusText.text = "Nenhum dossiê carregado" }
        }
    }

    private fun saveAppState() {
        val editor = prefs.edit()
        editor.putString("last_work_status", workStatusPrefix)
        editor.putString("last_direction", direction)
        editor.putString("last_service", selectedService)
        editor.putString("last_custom_service", customServiceText)
        editor.apply()
    }

    private fun loadAppState() {
        workStatusPrefix = prefs.getString("last_work_status", "KM INICIAL") ?: "KM INICIAL"
        val workStatusButtons = listOf(binding.workStatusPanel.btnWorkStatusInitial, binding.workStatusPanel.btnWorkStatusFinal, binding.workStatusPanel.btnWorkStatusKm)
        workStatusButtons.forEach { it.alpha = 0.6f }
        when (workStatusPrefix) {
            "KM INICIAL" -> binding.workStatusPanel.btnWorkStatusInitial.alpha = 1.0f
            "KM FINAL" -> binding.workStatusPanel.btnWorkStatusFinal.alpha = 1.0f
            "KM" -> binding.workStatusPanel.btnWorkStatusKm.alpha = 1.0f
        }

        direction = prefs.getString("last_direction", "CRESCENTE") ?: "CRESCENTE"
        val directionButtons = listOf(binding.directionPanel.btnDirectionAsc, binding.directionPanel.btnDirectionDesc)
        directionButtons.forEach { it.alpha = 0.6f }
        when (direction) {
            "CRESCENTE" -> binding.directionPanel.btnDirectionAsc.alpha = 1.0f
            "DECRESCENTE" -> binding.directionPanel.btnDirectionDesc.alpha = 1.0f
        }

        selectedService = prefs.getString("last_service", "NENHUM") ?: "NENHUM"
        customServiceText = prefs.getString("last_custom_service", "") ?: ""
        val allServiceButtons = listOf(
            binding.servicePanel.btnServiceDrenagem,
            binding.servicePanel.btnServiceCanteiro,
            binding.servicePanel.btnServiceRocada,
            binding.servicePanel.btnServiceAnimais,
            binding.servicePanel.btnServiceTapaBuracos,
            binding.servicePanel.btnServiceSinalizacao1,
            binding.servicePanel.btnServiceSinalizacao2,
            binding.servicePanel.btnServicePneus,
            binding.servicePanel.btnServiceLixo
        )
        allServiceButtons.forEach { it.alpha = 0.6f }
        val servicePanel = binding.servicePanel
        if (customServiceText.isNotBlank()) {
            servicePanel.customServiceInput.setText(customServiceText)
            servicePanel.activeServiceText.text = "Serviço Ativo: PERSONALIZADO"
        } else {
            val buttonToSelect = allServiceButtons.firstOrNull { it.text == selectedService.split(" ")[0] }
            buttonToSelect?.alpha = 1.0f
            servicePanel.activeServiceText.text = "Serviço Ativo: $selectedService"
        }
        updateLiveLegend()
    }

    private fun parseKML(kmlText: String): List<RoadPoint> {
        try {
            val doc = Jsoup.parse(kmlText, "", Parser.xmlParser())
            val placemarks = doc.select("Placemark")
            if (placemarks.isEmpty()) {
                runOnUiThread { Toast.makeText(this, "Nenhum 'Placemark' encontrado no KML.", Toast.LENGTH_LONG).show() }
                return emptyList()
            }
            return placemarks.mapNotNull { placemark ->
                val name = placemark.selectFirst("name")?.text()?.trim()
                val coords = placemark.selectFirst("coordinates")?.text()?.trim()
                if (name != null && coords != null) {
                    val km = "(\\d+([.,]\\d+)?)".toRegex().find(name.replace(',', '.'))?.value?.toDoubleOrNull()
                    val cleanedCoords = coords.lines().joinToString(""){ it.trim() }
                    val lonLat = cleanedCoords.split(',').mapNotNull { it.trim().toDoubleOrNull() }
                    if (km != null && lonLat.size >= 2) {
                        RoadPoint(GpsPoint(lonLat[1], lonLat[0]), km, name)
                    } else {
                        Log.w("KML_PARSER", "Placemark ignorado (Jsoup). Dados inválidos. Nome: '$name', Coords: '$coords'")
                        null
                    }
                } else {
                    Log.w("KML_PARSER", "Placemark ignorado (Jsoup). Faltando tag <name> ou <coordinates>.")
                    null
                }
            }.sortedBy { it.kilometer }
        } catch (e: Exception) {
            val errorMessage = "Erro inesperado ao processar KML: ${e.message}"
            Log.e("KML_PARSER", errorMessage, e)
            runOnUiThread { Toast.makeText(this, errorMessage, Toast.LENGTH_LONG).show() }
            return emptyList()
        }
    }

    private fun extractRoadName(placemarkName: String): String {
        val regex = "[A-Z]{2}\\s*[-_]?\\s*\\d+".toRegex(RegexOption.IGNORE_CASE)
        return regex.find(placemarkName)?.value?.uppercase()?.replace("\\s".toRegex(), "") ?: "Rodovia"
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
        fusedLocationClient.removeLocationUpdates(locationCallback)
    }

    private object PositionalInferenceEngine {
        fun findKilometerMarker(userLocation: GpsPoint, roadData: List<RoadPoint>, prefix: String, direction: String, roadName: String): String {
            if (roadData.size < 2) return "Dados de dossiê insuficientes."
            var closestSegmentIndex = -1
            var minDistance = Double.MAX_VALUE
            for (i in 0 until roadData.size - 1) {
                val distance = distanceToSegment(userLocation, roadData[i].point, roadData[i + 1].point)
                if (distance < minDistance) {
                    minDistance = distance
                    closestSegmentIndex = i
                }
            }
            if (minDistance > 0.1) {
                return "Fora da área de operação. Dist: ${(minDistance * 1000).toInt()}m"
            }
            val startPoint = roadData[closestSegmentIndex]
            val endPoint = roadData[closestSegmentIndex + 1]
            val segmentVectorLat = endPoint.point.latitude - startPoint.point.latitude
            val segmentVectorLon = endPoint.point.longitude - startPoint.point.longitude
            val userVectorLat = userLocation.latitude - startPoint.point.latitude
            val userVectorLon = userLocation.longitude - startPoint.point.longitude
            val segmentLengthSq = (segmentVectorLat * segmentVectorLat) + (segmentVectorLon * segmentVectorLon)
            if (segmentLengthSq == 0.0) {
                return "$prefix ${startPoint.kilometer.format(3)} $roadName $direction GO".replace("NENHUM ", "")
            }
            val t = (userVectorLat * segmentVectorLat + userVectorLon * segmentVectorLon) / segmentLengthSq
            val ratio = t.coerceIn(0.0, 1.0)
            val interpolatedKm = startPoint.kilometer + (endPoint.kilometer - startPoint.kilometer) * ratio
            val km = interpolatedKm.toInt()
            val meters = ((interpolatedKm - km) * 1000).toInt()

            // Corrige a formatação para sempre ter 3 dígitos nos metros
            val formattedMeters = String.format("%03d", meters)

            return "$prefix $km+$formattedMeters $roadName $direction GO".replace("NENHUM ", "")
        }

        private fun haversineDistance(p1: GpsPoint, p2: GpsPoint): Double {
            val r = 6371.0
            val dLat = Math.toRadians(p2.latitude - p1.latitude)
            val dLon = Math.toRadians(p2.longitude - p1.longitude)
            val a = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
                    Math.cos(Math.toRadians(p1.latitude)) * Math.cos(Math.toRadians(p2.latitude)) *
                    Math.sin(dLon / 2) * Math.sin(dLon / 2)
            return r * 2 * Math.atan2(Math.sqrt(a), Math.sqrt(1 - a))
        }

        private fun distanceToSegment(p: GpsPoint, v: GpsPoint, w: GpsPoint): Double {
            val l2 = (v.latitude - w.latitude).let { it * it } + (v.longitude - w.longitude).let { it * it }
            if (l2 == 0.0) return haversineDistance(p, v)
            var t = ((p.latitude - v.latitude) * (w.latitude - v.latitude) + (p.longitude - v.longitude) * (w.longitude - v.longitude)) / l2
            t = t.coerceIn(0.0, 1.0)
            val projection = GpsPoint(v.latitude + t * (w.latitude - v.latitude), v.longitude + t * (w.longitude - v.longitude))
            return haversineDistance(p, projection)
        }
    }

    companion object {
        private val REQUIRED_PERMISSIONS = mutableListOf(
            Manifest.permission.CAMERA,
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        ).apply {
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }.toTypedArray()
    }
}

private fun Double.format(digits: Int): String = "%.${digits}f".format(Locale.US, this)
