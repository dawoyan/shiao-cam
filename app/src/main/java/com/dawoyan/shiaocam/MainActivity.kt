package com.dawoyan.shiaocam

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.PointF
import android.graphics.Paint
import android.graphics.ImageDecoder
import android.graphics.Rect
import android.graphics.Path
import android.graphics.RectF
import android.location.Location
import android.location.LocationManager
import android.media.ExifInterface
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.view.Gravity
import android.view.MotionEvent
import android.view.GestureDetector
import android.view.ScaleGestureDetector
import android.view.View
import android.view.Surface
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.core.*
import kotlin.math.roundToInt
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.video.MediaStoreOutputOptions
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.face.FaceLandmark
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.label.ImageLabeling
import com.google.mlkit.vision.label.defaults.ImageLabelerOptions
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var shutter: TextView
    private var leftShutter: TextView? = null
    private lateinit var recordButton: TextView
    // The screen stays portrait (no restart on rotation, like a camera app); photos follow the phone's real orientation.
    private var deviceRotation = Surface.ROTATION_0
    private var deviceDegrees = 0
    private var iconAngle = 0f
    private val rotatingViews = mutableListOf<View>()
    private var orientationListener: android.view.OrientationEventListener? = null
    private lateinit var zoomRow: LinearLayout
    /** One button per real camera the phone lets apps use (plus the ultra-wide when it is reached by zooming out). */
    private class Lens(val factor: Float, val cameraId: String?, val zoom: Float?)
    private val zoomChips = mutableListOf<Pair<Lens, TextView>>()
    /** Chosen camera for the current side; null = the phone's default camera. */
    private var lensId: String? = null
    private var currentIntrinsic = 1f
    private lateinit var zoomSlider: ZoomSlider
    private val panoFiles = mutableListOf<java.io.File>()
    private var panoBusy = false
    private var panoGhost: ImageView? = null
    private lateinit var panoBar: LinearLayout
    private lateinit var panoDone: TextView
    private var macroZoomSet = false
    private var macroHint = "Macro · tap to focus"
    private val cameraModes = setOf("Document", "Macro", "Ultra", "Panorama", "Portrait stack", "Portrait HDR")
    private var ultraBusy = false
    private var stackBusy = false
    private var stacksProcessing = 0
    private lateinit var stackProgress: ProgressBar
    private val STACK_SHOTS = 6
    /** Until when a message in the status line stays (the live analysis would overwrite it at once). */
    private var statusHold = 0L
    private var videoCapture: VideoCapture<Recorder>? = null
    private var recording: Recording? = null
    private var recordingActive = false
    private var videoNeedsRebind = false
    private var videoQuality = "HD"
    private var videoAudio = true
    private var photoFormat = "JPEG"
    private var rawCaptureEnabled = false
    private var saveRaw = true
    private var countdownView: TextView? = null
    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecording() else toast("Microphone permission is needed. Turn off sound in video settings to record without it.")
    }
    private lateinit var flashButton: ImageView
    private lateinit var galleryButton: ImageView
    private lateinit var shutterBlink: View
    private var shutterVibrate = true
    private lateinit var timerButton: TextView
    private lateinit var exposure: SeekBar
    private lateinit var qualityIndicator: TextView
    private lateinit var levelIndicator: TextView
    private var lastQualityAnalysis = 0L
    private lateinit var sensorManager: SensorManager
    private var levelSensor: Sensor? = null
    private val filteredGravity = FloatArray(3)
    private var gravityReady = false
    private val levelListener = object : SensorEventListener {
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) { }
        override fun onSensorChanged(event: SensorEvent) {
            if (!gravityReady) { for (i in 0..2) filteredGravity[i] = event.values[i]; gravityReady = true }
            else for (i in 0..2) filteredGravity[i] = filteredGravity[i] * .8f + event.values[i] * .2f
            val x = filteredGravity[0]; val y = filteredGravity[1]
            val projection = kotlin.math.sqrt(x*x + y*y)
            if (projection < 2f) { setLevelIndicator(null); return }
            val horizontal = when (deviceRotation) { Surface.ROTATION_90, Surface.ROTATION_270 -> y; else -> x }
            setLevelIndicator(kotlin.math.abs(horizontal) / projection < .05234f)
        }
    }
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null
    private var facing = CameraSelector.LENS_FACING_BACK
    private var flash = ImageCapture.FLASH_MODE_OFF
    private var timerSeconds = 0
    private var restoredZoom = 1f
    private var zoomPending = false
    private val stillZoom = StillZoomProbe()
    private var zoomGeneration = 0
    private var waitingForViewport = false
    private var photoType = "Auto"
    private var selectedMode = "Auto"
    private var suggestedMode = "Auto"
    private var pendingMode = "Auto"
    private var pendingCount = 0
    private lateinit var modeButton: TextView
    private val labeler = ImageLabeling.getClient(ImageLabelerOptions.Builder().setConfidenceThreshold(0.6f).build())
    private var locationEnabled = false
    private var aiEnabled = true
    private var portraitColor = "Natural"
    private var beautyStrength = 0
    private var autoFaceLight = true
    private var animalStrength = 40
    private val beautyExecutor = Executors.newSingleThreadExecutor()
    private val beautyDetector = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_ACCURATE).setLandmarkMode(FaceDetectorOptions.LANDMARK_MODE_ALL).build())
    private val locationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        locationEnabled = permissions.values.any { it }
        getPreferences(MODE_PRIVATE).edit().putBoolean("location", locationEnabled).apply()
        if (locationEnabled) startLocationUpdates() else toast("Location permission was not granted")
    }
    private val lookLocationPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { permissions ->
        if (permissions.values.any { it }) { startLocationUpdates(); lookLocation()?.let { updateLookLocation(it) } }
        else toast("Location reset is unavailable; temporary looks reset each day")
    }
    private val locationListener = android.location.LocationListener { location -> updateLookLocation(location) }
    private var lastAnalysis = 0L
    private var lastFocus = 0L
    private var isCapturing = false
    /** Photos the camera is still writing; the shutter stays free, only recording waits for them. */
    private var photosInFlight = 0
    private var pendingCapture = false
    @Volatile private var recoveringEdit = true
    private val displayExecutor = Executors.newSingleThreadExecutor()
    private var captureGeneration = 0
    private var lastPhoto: android.net.Uri? = null
    private var photoSequence = 0L
    private var pendingPhotoSequence: Long? = null
    private var pendingPhotoFrame: Bitmap? = null
    private var pendingPhotoViewer: View? = null
    private var photoViewer: View? = null
    private var resetLookInViewer: (() -> Unit)? = null
    private var cropEditor: View? = null
    private lateinit var docOverlay: DocOverlay
    private lateinit var docButton: TextView
    private var docReview: View? = null
    private val textRecognizer by lazy { com.google.mlkit.vision.text.TextRecognition.getClient(com.google.mlkit.vision.text.latin.TextRecognizerOptions.DEFAULT_OPTIONS) }
    private var pageEditor: View? = null
    /** Skipped pages in the review, by page key (kept while the review is reopened). */
    private val docSkipped = mutableSetOf<String>()
    /** Last yellow outline seen live, corners TL,TR,BR,BL normalised to the preview, and when. */
    private var liveQuad: FloatArray? = null
    private var liveQuadAt = 0L
    private var docProcessing = 0
    private var lastDocDetect = 0L
    private lateinit var cameraRoot: FrameLayout
    private val main = Handler(Looper.getMainLooper())
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val detector = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).setMinFaceSize(.12f).build())
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startCamera() else status.text = "Camera permission is needed. Enable it in app settings." }
    // Take the photo the moment the finger touches the shutter, not when it lifts (TalkBack still uses click).
    private val shutterTouch = View.OnTouchListener { _, event -> if (event.actionMasked == MotionEvent.ACTION_DOWN) requestCapture(); true }
    /** "●" = ready: a camera icon (so it never looks like the round record button); digits = self-timer countdown. */
    private fun setShutterText(value: String) {
        for (b in listOfNotNull(shutter, leftShutter)) {
            if (value == "●") { b.text = ""; b.foreground = ContextCompat.getDrawable(this, R.drawable.ic_shutter_camera); b.foregroundGravity = Gravity.CENTER }
            else { b.text = value; b.foreground = null }
        }
    }
    private fun setShutterAlpha(value: Float) { shutter.alpha = value; leftShutter?.alpha = value }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun pill(color: Int, radius: Float = 24f, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius.toInt()).toFloat(); if(stroke != Color.TRANSPARENT) setStroke(dp(2),stroke) }
    private fun scrim(top: Boolean) = GradientDrawable(if (top) GradientDrawable.Orientation.TOP_BOTTOM else GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(0xEF101217.toInt(), 0xD91A1D25.toInt(), 0x001A1D25)).apply { gradientType = GradientDrawable.LINEAR_GRADIENT }
    private fun action(text: String, description: String = text, block: () -> Unit) = TextView(this).apply {
        this.text = text; contentDescription = description; setTextColor(0xFFF1F1F7.toInt()); textSize = 14f; gravity = Gravity.CENTER
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        setPadding(dp(14),dp(10),dp(14),dp(10)); background = pill(0xCC30343F.toInt(), 24f); setOnClickListener { block() }
    }
    /** Round icon button; long-press shows its name. */
    private fun iconAction(icon: Int, description: String, block: () -> Unit) = ImageView(this).apply {
        setImageResource(icon); contentDescription = description; tooltipText = description
        scaleType = ImageView.ScaleType.CENTER; background = pill(0xCC30343F.toInt(), 24f); setOnClickListener { block() }
    }
    private fun updateTimerButton() {
        timerButton.setCompoundDrawablesWithIntrinsicBounds(if (timerSeconds == 0) R.drawable.ic_timer_off else R.drawable.ic_timer, 0, 0, 0)
        timerButton.text = if (timerSeconds == 0) "" else " ${timerSeconds}s"
        timerButton.contentDescription = if (timerSeconds == 0) "Self timer off" else "Self timer ${timerSeconds} seconds"
    }
    /**
     * A firm 45 ms buzz. Predefined "click" effects are dropped on many phones when touch vibration is off,
     * so this is an explicit one-shot marked as hardware feedback (like a physical shutter button).
     */
    private fun vibrateShutter() {
        if (!shutterVibrate) return
        try {
            val vibrator = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) (getSystemService(VIBRATOR_MANAGER_SERVICE) as android.os.VibratorManager).defaultVibrator else @Suppress("DEPRECATION") (getSystemService(VIBRATOR_SERVICE) as android.os.Vibrator)
            if (!vibrator.hasVibrator()) return
            val effect = android.os.VibrationEffect.createOneShot(45, if (vibrator.hasAmplitudeControl()) 255 else android.os.VibrationEffect.DEFAULT_AMPLITUDE)
            if (Build.VERSION.SDK_INT >= 33) vibrator.vibrate(effect, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_HARDWARE_FEEDBACK))
            else @Suppress("DEPRECATION") vibrator.vibrate(effect, android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_ASSISTANCE_SONIFICATION).setContentType(android.media.AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
        } catch (_: Exception) { }
    }
    /**
     * Instant "photo taken": the frame on screen freezes, shrinks and flies into the gallery button,
     * while the live camera keeps running underneath for the next shot.
     */
    private fun shutterFeedback() {
        for (b in listOfNotNull<View>(shutter, leftShutter)) { b.animate().cancel(); b.scaleX = .86f; b.scaleY = .86f; b.animate().scaleX(1f).scaleY(1f).setDuration(180).start() }
        val frame = try { preview.bitmap } catch (_: Exception) { null }
        if (frame == null || preview.width == 0) {
            shutterBlink.animate().cancel(); shutterBlink.alpha = 1f; shutterBlink.visibility = View.VISIBLE
            shutterBlink.animate().alpha(0f).setDuration(260).withEndAction { shutterBlink.visibility = View.GONE }.start(); return
        }
        val radius = dp(28).toFloat()
        val flyer = ImageView(this).apply {
            setImageBitmap(frame); scaleType = ImageView.ScaleType.FIT_XY
            outlineProvider = object : android.view.ViewOutlineProvider() { override fun getOutline(view: View, outline: android.graphics.Outline) { outline.setRoundRect(0, 0, view.width, view.height, radius) } }
            clipToOutline = true
        }
        cameraRoot.addView(flyer, 1, FrameLayout.LayoutParams(preview.width, preview.height).apply { leftMargin = preview.left - cameraRoot.paddingLeft; topMargin = preview.top - cameraRoot.paddingTop })
        val from = IntArray(2); val to = IntArray(2); preview.getLocationInWindow(from); galleryButton.getLocationInWindow(to)
        val scale = galleryButton.height * 1.15f / preview.height
        val dx = to[0] + galleryButton.width / 2f - (from[0] + preview.width / 2f); val dy = to[1] + galleryButton.height / 2f - (from[1] + preview.height / 2f)
        // A quick dip so the moment registers, then the shot flies to the corner.
        flyer.alpha = .55f
        flyer.animate().alpha(1f).scaleX(.9f).scaleY(.9f).setDuration(70).withEndAction {
            flyer.animate().scaleX(scale).scaleY(scale).translationX(dx).translationY(dy).setDuration(380).setInterpolator(android.view.animation.AccelerateDecelerateInterpolator()).withEndAction {
                cameraRoot.removeView(flyer); frame.recycle()
                galleryButton.animate().cancel(); galleryButton.scaleX = 1.18f; galleryButton.scaleY = 1.18f; galleryButton.animate().scaleX(1f).scaleY(1f).setDuration(160).start()
            }.start()
        }.start()
    }
    private fun refreshGalleryThumb(uri: android.net.Uri? = lastPhoto) {
        if (uri == null) return
        val sequence = photoSequence
        beautyExecutor.execute {
            val thumb = try { contentResolver.loadThumbnail(uri, android.util.Size(dp(112), dp(112)), null) } catch (_: Exception) { null }
            main.post { if (thumb != null && !isDestroyed && sequence == photoSequence && pendingPhotoSequence == null) { galleryButton.setImageBitmap(thumb); galleryButton.scaleType = ImageView.ScaleType.CENTER_CROP } }
        }
    }
    private fun beginPhoto(): Long {
        val sequence = ++photoSequence
        pendingPhotoSequence = sequence
        pendingPhotoFrame = try { preview.bitmap } catch (_: Exception) { null }
        pendingPhotoFrame?.let { galleryButton.setImageBitmap(it); galleryButton.scaleType = ImageView.ScaleType.CENTER_CROP }
        return sequence
    }
    private fun showPendingPhoto() {
        val viewer = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isClickable = true }
        val image = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; setImageBitmap(pendingPhotoFrame); contentDescription = "Latest capture preview" }
        viewer.addView(image, FrameLayout.LayoutParams(-1, -1))
        viewer.addView(ProgressBar(this).apply { isIndeterminate = true; contentDescription = "Processing photo" }, FrameLayout.LayoutParams(dp(44), dp(44), Gravity.CENTER))
        val message = TextView(this).apply { text = "Processing latest photo…"; setTextColor(Color.WHITE); setBackgroundColor(0x99000000.toInt()); gravity = Gravity.CENTER; textSize = 16f; setPadding(dp(16), dp(12), dp(16), dp(12)) }
        viewer.addView(message, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
        val back = iconAction(R.drawable.ic_back, "Back to camera") { closePhotoViewer() }
        viewer.addView(back, FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP or Gravity.START))
        photoViewer = viewer; pendingPhotoViewer = viewer
        cameraRoot.addView(viewer, FrameLayout.LayoutParams(-1, -1))
    }
    private fun showCapturedFrame(sequence: Long, source: ImageDecoder.Source) {
        displayExecutor.execute {
            val bitmap = try { ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > 1600) decoder.setTargetSize(maxOf(1, info.size.width * 1600 / longest), maxOf(1, info.size.height * 1600 / longest))
            } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            main.post {
                if (bitmap != null && sequence == photoSequence && pendingPhotoSequence == sequence && !isDestroyed) {
                    pendingPhotoFrame = bitmap
                    (pendingPhotoViewer as? FrameLayout)?.getChildAt(0)?.let { (it as? ImageView)?.setImageBitmap(bitmap) }
                    galleryButton.setImageBitmap(bitmap); galleryButton.scaleType = ImageView.ScaleType.CENTER_CROP
                }
            }
        }
    }
    private fun finishTrackedPhoto(sequence: Long, uri: android.net.Uri?) {
        if (sequence != photoSequence) return
        pendingPhotoSequence = null
        pendingPhotoFrame = null
        if (uri != null) finishPhoto(uri) else refreshGalleryThumb()
        if (photoViewer === pendingPhotoViewer && pendingPhotoViewer != null) {
            closePhotoViewer()
            if (uri != null) openGallery(reviewUri = uri) else toast("Photo could not be saved")
        }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        facing = savedInstanceState?.getInt("facing",CameraSelector.LENS_FACING_BACK) ?: CameraSelector.LENS_FACING_BACK
        flash = savedInstanceState?.getInt("flash",ImageCapture.FLASH_MODE_OFF) ?: ImageCapture.FLASH_MODE_OFF
        timerSeconds = 0
        restoredZoom = savedInstanceState?.getFloat("zoom",1f) ?: 1f
        locationEnabled = getPreferences(MODE_PRIVATE).getBoolean("location", false)
        aiEnabled = getPreferences(MODE_PRIVATE).getBoolean("aiEnabled", true)
        beautyStrength = getPreferences(MODE_PRIVATE).getInt("beautyStrength", 0)
        autoFaceLight = getPreferences(MODE_PRIVATE).getBoolean("autoFaceLight", true)
        animalStrength = getPreferences(MODE_PRIVATE).getInt("animalStrength", 40)
        portraitColor = getPreferences(MODE_PRIVATE).getString("portraitColor", "Natural") ?: "Natural"
        if (!getPreferences(MODE_PRIVATE).contains("defaultLook") && portraitColor in listOf("iPhone", "Pixel")) getPreferences(MODE_PRIVATE).edit().putString("defaultLook", PhotoLook(base = portraitColor).json().toString()).apply()
        val lookPrefs = getPreferences(MODE_PRIVATE)
        if (!lookPrefs.getBoolean("cleanPixelDefault", false)) {
            val selected = readLook("defaultLook")
            val edit = lookPrefs.edit().putBoolean("cleanPixelDefault", true)
            if (selected?.base == "Pixel") edit.putString("defaultLook", PhotoLook(base = "Pixel").json().toString()).remove("temporaryLook").remove("lookDay").remove("lookAnchorLat").remove("lookAnchorLon").remove("lookAnchorAccuracy")
            edit.apply()
        }
        videoQuality = getPreferences(MODE_PRIVATE).getString("videoQuality", "HD") ?: "HD"
        shutterVibrate = getPreferences(MODE_PRIVATE).getBoolean("shutterVibrate", true)
        videoAudio = getPreferences(MODE_PRIVATE).getBoolean("videoAudio", true)
        val photoPrefs = getPreferences(MODE_PRIVATE)
        if (!photoPrefs.getBoolean("rawReviewIntroduced", false)) photoPrefs.edit().putString("photoFormat", "RAW + JPEG").putBoolean("rawReviewIntroduced", true).apply()
        val oldFormat = photoPrefs.getString("photoFormat", "RAW + JPEG") ?: "RAW + JPEG"
        if (!photoPrefs.contains("saveRaw")) photoPrefs.edit().putBoolean("saveRaw", oldFormat == "RAW + JPEG").putString("photoFormat", if (oldFormat == "HEIC") "HEIC" else "JPEG").apply()
        if (!photoPrefs.getBoolean("rawOffForSpeed", false)) photoPrefs.edit().putBoolean("saveRaw", false).putBoolean("rawOffForSpeed", true).apply()
        photoFormat = photoPrefs.getString("photoFormat", "JPEG") ?: "JPEG"
        saveRaw = photoPrefs.getBoolean("saveRaw", false)
        lastPhoto = getPreferences(MODE_PRIVATE).getString("lastPhoto", null)?.let { android.net.Uri.parse(it) }
        val prefs = getPreferences(MODE_PRIVATE)
        if (!prefs.getBoolean("autoModeMigrated", false)) prefs.edit().putString("photoType", "Auto").putBoolean("autoModeMigrated", true).apply()
        selectedMode = prefs.getString("photoType", "Auto") ?: "Auto"
        photoType = if (selectedMode == "Auto") "Auto" else selectedMode
        beautyExecutor.execute {
            val recovered = EditRecovery.recover(applicationContext)
            lastPhoto?.let { latest -> val source = sourceFor(latest); if (source != latest) hideReviewSource(latest, source) }
            main.post { recoveringEdit = !recovered; if (!recovered && !isDestroyed) toast("Photo recovery is pending. Free storage and reopen Smart Cam.") else drainPendingCapture() }
            tidyStacks()
        }
        window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        cameraRoot = root
        sensorManager = getSystemService(SENSOR_SERVICE) as SensorManager
        levelSensor = sensorManager.getDefaultSensor(Sensor.TYPE_GRAVITY) ?: sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(safe.left, safe.top, safe.right, safe.bottom)
            insets
        }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }; root.addView(preview, FrameLayout.LayoutParams(-1,-1))
        docOverlay = DocOverlay(this).apply { visibility = View.GONE }; root.addView(docOverlay, FrameLayout.LayoutParams(-1,-1))
        zoomSlider = ZoomSlider(this).apply { onZoom = { v -> camera?.let { c -> requestZoom(c, v) } }; contentDescription = "Zoom" }
        root.addView(zoomSlider, FrameLayout.LayoutParams(dp(130), dp(320), Gravity.RIGHT or Gravity.CENTER_VERTICAL).apply { topMargin = -dp(40) })
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12),dp(8),dp(12),dp(12)); background = scrim(true) }
        val brand = TextView(this).apply { text = "Smart Cam"; setTextColor(0xFFF0F0F8.toInt()); textSize = 17f; letterSpacing = .02f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        top.addView(brand, LinearLayout.LayoutParams(0,-2,1f))
        flashButton = iconAction(R.drawable.ic_flash_off, "Flash off") { if (camera?.cameraInfo?.hasFlashUnit() == true) { flash = if (flash == ImageCapture.FLASH_MODE_OFF) ImageCapture.FLASH_MODE_ON else ImageCapture.FLASH_MODE_OFF; capture?.flashMode = flash; updateFlash() } }
        top.addView(flashButton, LinearLayout.LayoutParams(dp(44), dp(44)))
        timerButton = action("", "Self timer") { timerSeconds = when(timerSeconds) { 0 -> 3; 3 -> 10; else -> 0 }; updateTimerButton() }.apply { setPadding(dp(10),0,dp(10),0); compoundDrawablePadding = 0 }; updateTimerButton(); top.addView(timerButton, LinearLayout.LayoutParams(-2, dp(44)).apply { setMargins(dp(8),0,dp(8),0); width = LinearLayout.LayoutParams.WRAP_CONTENT }); timerButton.minWidth = dp(44)
        top.addView(iconAction(R.drawable.ic_settings, "Settings") { if (recordingActive) toast("Stop recording to change settings") else if (stackBusy) toast("Wait for the stack capture to finish") else showSettings() }, LinearLayout.LayoutParams(dp(44), dp(44))); root.addView(top,FrameLayout.LayoutParams(-1,-2,Gravity.TOP).apply { if (landscape) rightMargin = dp(150) })
        val indicators = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8),dp(3),dp(8),dp(3)); background = pill(0xCC262A33.toInt(), 28f) }
        qualityIndicator = TextView(this).apply { text = "●"; textSize = 20f; setTextColor(0xFFB0B7BC.toInt()); gravity = Gravity.CENTER; contentDescription = "Photo quality: measuring" }
        levelIndicator = TextView(this).apply { text = "⊖"; textSize = 21f; setTextColor(0xFFB0B7BC.toInt()); gravity = Gravity.CENTER; contentDescription = "Camera level: unavailable" }
        indicators.addView(qualityIndicator, LinearLayout.LayoutParams(dp(36),dp(36)))
        indicators.addView(levelIndicator, LinearLayout.LayoutParams(dp(36),dp(36)))
        root.addView(indicators,FrameLayout.LayoutParams(-2,-2,Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply { topMargin = dp(64); if (landscape) rightMargin = dp(150) })
        top.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> val params = indicators.layoutParams as FrameLayout.LayoutParams; val offset = top.height + dp(6); if (params.topMargin != offset) { params.topMargin = offset; indicators.layoutParams = params } }
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(12),dp(12),dp(12),dp(12)); background = scrim(false) }
        status = TextView(this).apply { text = "Starting camera…"; setTextColor(0xFFD4D8E8.toInt()); textSize = 12f; letterSpacing = .02f; gravity = Gravity.CENTER; maxLines = 1 }; panel.addView(status, LinearLayout.LayoutParams(-1,dp(24)))
        modeButton = action("Auto", "Choose photo mode") { showModePicker() }.apply { setTextColor(0xFF182338.toInt()); background = pill(0xFFD3E3FF.toInt(), 24f); typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL) }
        panel.addView(modeButton, LinearLayout.LayoutParams(-2, dp(40)))
        stackProgress = ProgressBar(this).apply { isIndeterminate = true; visibility = View.GONE; contentDescription = "Photo stacks processing in background" }
        panel.addView(stackProgress, LinearLayout.LayoutParams(dp(24), dp(24)))
        val exposureRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        exposureRow.addView(TextView(this).apply { text = "☼"; setTextColor(Color.WHITE) })
        exposure = SeekBar(this).apply { max = 100; progress = 50; contentDescription = "Exposure compensation"; progressTintList = android.content.res.ColorStateList.valueOf(0xFFB9CBF4.toInt()); thumbTintList = android.content.res.ColorStateList.valueOf(0xFFD3E3FF.toInt()) }
        exposure.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {} ; override fun onStopTrackingTouch(s: SeekBar?) {} ; override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) camera?.let { c -> val state = c.cameraInfo.exposureState; val r = state.exposureCompensationRange; if(state.isExposureCompensationSupported) c.cameraControl.setExposureCompensationIndex(r.lower + (r.upper-r.lower)*p/100) } } })
        exposureRow.addView(exposure,LinearLayout.LayoutParams(0,dp(36),1f)); panel.addView(exposureRow, LinearLayout.LayoutParams(-1,dp(36)))
        zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        panel.addView(zoomRow, LinearLayout.LayoutParams(-1,dp(36)))
        val row = LinearLayout(this).apply { orientation = if (landscape) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        val gallery = iconAction(R.drawable.ic_gallery, "Open last photo or video") { if (selectedMode == "Document" && DocScanner.sessionPages(this).isNotEmpty()) openDocumentReview() else openGallery() }.apply { clipToOutline = true }; galleryButton = gallery; refreshGalleryThumb(getPreferences(MODE_PRIVATE).getString("lastMedia", null)?.let { android.net.Uri.parse(it) } ?: lastPhoto); val flip = iconAction(R.drawable.ic_flip, "Switch camera") { switchCamera() }
        shutter = TextView(this).apply { contentDescription = "Take photo"; text = "●"; textSize = 48f; setTextColor(0xFFF2F4FF.toInt()); gravity = Gravity.CENTER; background = pill(0xFF2B303C.toInt(),50f,0xFFE1E7FF.toInt()); setOnClickListener { requestCapture() }; setOnTouchListener(shutterTouch) }
        recordButton = action("●", "Start video recording") { toggleRecording() }.apply { textSize = 27f; setTextColor(0xFFFFB4AB.toInt()); background = pill(0xFF492B30.toInt(),50f,0xFFFFB4AB.toInt()) }
        if (landscape) {
            val utilities = LinearLayout(this).apply { gravity = Gravity.CENTER }
            utilities.addView(gallery, LinearLayout.LayoutParams(dp(50),dp(48))); utilities.addView(flip, LinearLayout.LayoutParams(dp(50),dp(48)))
            val captureRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
            captureRow.addView(shutter,LinearLayout.LayoutParams(dp(64),dp(64))); captureRow.addView(recordButton,LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginStart = dp(6) })
            row.addView(utilities); row.addView(captureRow)
        }
        else { row.addView(gallery,LinearLayout.LayoutParams(dp(56),dp(48))); row.addView(shutter,LinearLayout.LayoutParams(dp(72),dp(72)).apply { setMargins(dp(12),0,dp(12),0) }); row.addView(recordButton,LinearLayout.LayoutParams(dp(52),dp(52)).apply { marginEnd = dp(12) }); row.addView(flip,LinearLayout.LayoutParams(dp(56),dp(48))) }
        panoDone = action("✓ Make panorama", "Join the photos into a panorama") { makePanorama() }.apply { setTextColor(0xFF1B1B1B.toInt()); background = pill(0xFFFFD600.toInt(), 24f) }
        panoBar = LinearLayout(this).apply { gravity = Gravity.CENTER; visibility = View.GONE }
        panoBar.addView(panoDone, LinearLayout.LayoutParams(-2, dp(44)))
        panoBar.addView(iconAction(R.drawable.ic_delete, "Cancel panorama") { resetPanorama() }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(10) })
        panel.addView(panoBar, LinearLayout.LayoutParams(-2, -2).apply { bottomMargin = dp(8) })
        docButton = action("", "Finish document") { openDocumentReview() }.apply { setCompoundDrawablesWithIntrinsicBounds(R.drawable.ic_document, 0, 0, 0); compoundDrawablePadding = dp(8); setTextColor(0xFF1B1B1B.toInt()); compoundDrawableTintList = android.content.res.ColorStateList.valueOf(0xFF1B1B1B.toInt()); background = pill(0xFFFFD600.toInt(), 24f); visibility = View.GONE }
        panel.addView(docButton, LinearLayout.LayoutParams(-2, dp(44)).apply { bottomMargin = dp(8) })
        panel.addView(row)
        root.addView(panel, if (landscape) FrameLayout.LayoutParams(dp(150),-1,Gravity.RIGHT) else FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM))
        if (landscape) {
            leftShutter = TextView(this).apply { contentDescription = "Take photo, left side"; text = "●"; textSize = 48f; setTextColor(0xFFF2F4FF.toInt()); gravity = Gravity.CENTER; background = pill(0xFF2B303C.toInt(),50f,0xFFE1E7FF.toInt()); setOnClickListener { requestCapture() }; setOnTouchListener(shutterTouch) }
            root.addView(leftShutter, FrameLayout.LayoutParams(dp(64), dp(64), Gravity.LEFT or Gravity.CENTER_VERTICAL).apply { marginStart = dp(12) })
        }
        shutterBlink = View(this).apply { setBackgroundColor(Color.BLACK); visibility = View.GONE; isClickable = false }
        root.addView(shutterBlink, 1, FrameLayout.LayoutParams(-1, -1))
        setContentView(root); ViewCompat.requestApplyInsets(root); updateModeLabel(); updateDocumentUi()
        setShutterText("●")
        rotatingViews.addAll(listOf(flashButton, timerButton, galleryButton, flip, recordButton, qualityIndicator, levelIndicator)); (0 until top.childCount).map { top.getChildAt(it) }.filter { it is ImageView }.forEach { if (it !in rotatingViews) rotatingViews.add(it) }; (0 until zoomRow.childCount).forEach { rotatingViews.add(zoomRow.getChildAt(it)) }
        orientationListener = object : android.view.OrientationEventListener(this) {
            override fun onOrientationChanged(o: Int) {
                if (o == ORIENTATION_UNKNOWN) return
                val diff = Math.abs(((o - deviceDegrees + 540) % 360) - 180)
                if (diff <= 55) return
                deviceDegrees = ((o + 45) / 90 % 4) * 90
                deviceRotation = when (deviceDegrees) { 90 -> Surface.ROTATION_270; 180 -> Surface.ROTATION_180; 270 -> Surface.ROTATION_90; else -> Surface.ROTATION_0 }
                capture?.targetRotation = deviceRotation
                if (!recordingActive) videoCapture?.targetRotation = deviceRotation
                var target = -deviceDegrees.toFloat(); while (target - iconAngle > 180) target -= 360; while (target - iconAngle < -180) target += 360
                iconAngle = target
                for (v in rotatingViews) v.animate().rotation(iconAngle).setDuration(220).start()
            }
        }
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { if (pageEditor != null) closePageEditor() else if (docReview != null) closeDocumentReview() else if (cropEditor != null) closeCropEditor() else if (photoViewer != null) closePhotoViewer() else openGallery() }
        })
        if (savedInstanceState?.getBoolean("showingPhoto") == true) openGallery()
        val scale = ScaleGestureDetector(this, object: ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { camera?.let { c -> val z = c.cameraInfo.zoomState.value ?: return true; requestZoom(c, (z.zoomRatio*d.scaleFactor).coerceIn(z.minZoomRatio,z.maxZoomRatio)) }; return true } })
        var scaled = false
        preview.setOnTouchListener { _, event -> if(event.actionMasked == MotionEvent.ACTION_DOWN) scaled = false; if(event.pointerCount > 1) scaled = true; scale.onTouchEvent(event); if(event.actionMasked == MotionEvent.ACTION_UP && !scaled) { lastFocus = SystemClock.elapsedRealtime(); val point = preview.meteringPointFactory.createPoint(event.x,event.y); camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build()); status.text = "Focus set" }; true }
        if (ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }
    private fun updateFlash() { flashButton.setImageResource(if (flash == ImageCapture.FLASH_MODE_OFF) R.drawable.ic_flash_off else R.drawable.ic_flash_on); flashButton.contentDescription = if (flash == ImageCapture.FLASH_MODE_OFF) "Flash off" else "Flash on"; flashButton.tooltipText = flashButton.contentDescription; flashButton.alpha = if(camera?.cameraInfo?.hasFlashUnit() == true) 1f else .45f }
    private fun startCamera() { preview.previewStreamState.observe(this) { drainPendingCapture() }; val future = ProcessCameraProvider.getInstance(this); future.addListener({ try { provider = future.get(); bindCamera() } catch(e: Exception) { pendingCapture = false; status.text = "Camera unavailable: ${e.localizedMessage}" } }, ContextCompat.getMainExecutor(this)) }
    private fun buildVideoCapture(): VideoCapture<Recorder> {
        val quality = when (videoQuality) { "SD" -> Quality.SD; "FHD" -> Quality.FHD; "UHD" -> Quality.UHD; else -> Quality.HD }
        val selector = QualitySelector.from(quality, FallbackStrategy.lowerQualityOrHigherThan(quality))
        return VideoCapture.withOutput(Recorder.Builder().setQualitySelector(selector).build()).apply { targetRotation = deviceRotation }
    }
    private fun requestZoom(target: Camera, ratio: Float) {
        val generation = ++zoomGeneration
        zoomPending = true
        val future = target.cameraControl.setZoomRatio(ratio)
        future.addListener({
            if (generation == zoomGeneration) {
                zoomPending = false
                try { future.get() } catch (_: Exception) { if (!isDestroyed) toast("Could not apply zoom") }
                drainPendingCapture()
            }
        }, ContextCompat.getMainExecutor(this))
    }
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun bindCamera() {
        if (recordingActive) return
        val viewport = preview.viewPort
        if (viewport == null) {
            if (!waitingForViewport) {
                waitingForViewport = true
                preview.viewTreeObserver.addOnGlobalLayoutListener(object : android.view.ViewTreeObserver.OnGlobalLayoutListener {
                    override fun onGlobalLayout() {
                        if (preview.viewPort != null) {
                            preview.viewTreeObserver.removeOnGlobalLayoutListener(this)
                            waitingForViewport = false
                            if (!isDestroyed && !isFinishing) bindCamera()
                        }
                    }
                })
            }
            return
        }
        try {
            val p = provider ?: return; capture = null; zoomGeneration++; zoomPending = false; p.unbindAll()
            val selector = cameraSelector()
            // Macro: the lens's close-focus mode (when it has one), focus before each shot, strongest sharpening, 2× to fill the frame.
            val macroMode = selectedMode == "Macro"
            val lensInfo = try { Camera2CameraInfo.from(p.getCameraInfo(selector)) } catch (_: Exception) { null }
            val macroAf = macroMode && lensInfo?.getCameraCharacteristic(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)?.contains(android.hardware.camera2.CameraMetadata.CONTROL_AF_MODE_MACRO) == true
            val minFocus = lensInfo?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
            macroHint = if (minFocus > 0f) "Macro · hold about ${maxOf(2, (100f / minFocus).roundToInt())} cm away · tap to focus" else "Macro · this lens has fixed focus"
            val pv = Preview.Builder().setTargetRotation(preview.display.rotation).apply { if (macroAf) Camera2Interop.Extender(this).setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE, android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_MACRO) }.build().also { it.setSurfaceProvider(preview.surfaceProvider) }
            val documentMode = selectedMode == "Document"
            rawCaptureEnabled = !documentMode && selectedMode !in setOf("Ultra", "Panorama", "Portrait stack", "Portrait HDR") && saveRaw && ImageCapture.getImageCaptureCapabilities(p.getCameraInfo(selector)).supportedOutputFormats.contains(ImageCapture.OUTPUT_FORMAT_RAW_JPEG)
            if (saveRaw && !rawCaptureEnabled) toast("RAW is unavailable on this camera; using JPEG")
            // Zero shutter lag saves the frame from the moment of the tap (CameraX falls back to minimum latency
            // when the phone, flash or RAW cannot use it). It needs VideoCapture unbound, so video binds on record.
            // Documents: focus before the shot (maximize quality) and the camera's strongest edge sharpening.
            fun makeShot(zsl: Boolean) = ImageCapture.Builder().setCaptureMode(if (documentMode || macroMode || selectedMode in setOf("Portrait stack", "Portrait HDR")) ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY else if (zsl && !rawCaptureEnabled) ImageCapture.CAPTURE_MODE_ZERO_SHUTTER_LAG else ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setJpegQuality(if (documentMode) 100 else 95).setTargetRotation(deviceRotation).setFlashMode(flash).apply { if (rawCaptureEnabled) setOutputFormat(ImageCapture.OUTPUT_FORMAT_RAW_JPEG); Camera2Interop.Extender(this).setSessionCaptureCallback(stillZoom).apply { if (documentMode || macroMode) setCaptureRequestOption(android.hardware.camera2.CaptureRequest.EDGE_MODE, android.hardware.camera2.CaptureRequest.EDGE_MODE_HIGH_QUALITY); if (macroAf) setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE, android.hardware.camera2.CaptureRequest.CONTROL_AF_MODE_MACRO) } }.build()
            var shot = makeShot(true)
            val analysis = ImageAnalysis.Builder().setTargetRotation(preview.display.rotation).setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build().also { it.setAnalyzer(analysisExecutor) { frame -> analyze(frame) } }
            fun bindGroup(vararg useCases: UseCase): Camera {
                val group = UseCaseGroup.Builder().setViewPort(viewport)
                useCases.forEach { group.addUseCase(it) }
                return p.bindToLifecycle(this, selector, group.build())
            }
            videoNeedsRebind = true
            camera = try { bindGroup(pv,shot,analysis) } catch (_: Exception) {
                p.unbindAll(); shot = makeShot(false); try { bindGroup(pv,shot,analysis) }
                catch (_: Exception) { p.unbindAll(); qualityIndicator.setTextColor(0xFFB0B7BC.toInt()); qualityIndicator.contentDescription = "Photo quality unavailable with this camera"; shot = makeShot(false); bindGroup(pv,shot) }
            }
            capture = shot; videoCapture = null
            stillZoom.activeArray = camera?.let { c -> try { Camera2CameraInfo.from(c.cameraInfo).getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE) } catch (_: Exception) { null } }
            camera?.cameraInfo?.cameraState?.observe(this) { drainPendingCapture() }
            exposure.isEnabled = camera?.cameraInfo?.exposureState?.isExposureCompensationSupported == true
            updateFlash(); applyPreset(); camera?.let { c -> c.cameraInfo.zoomState.value?.let { z -> if (kotlin.math.abs(restoredZoom - 1f) > .001f) requestZoom(c, restoredZoom.coerceIn(z.minZoomRatio,z.maxZoomRatio)) } }; restoredZoom = 1f; updateTimerButton(); status.text = "$photoType · Tap to focus"
            camera?.let { c -> c.cameraInfo.zoomState.value?.let { z ->
                buildLensChips(p, c, z)
                if (macroMode && z.zoomRatio < 1.5f && z.maxZoomRatio >= 2f) { requestZoom(c, 2f); macroZoomSet = true }
                else if (!macroMode && macroZoomSet) { requestZoom(c, 1f); macroZoomSet = false }
            }; c.cameraInfo.zoomState.observe(this) { zoomSlider.setRange(it.minZoomRatio, it.maxZoomRatio); updateZoomChips(it.zoomRatio) } }
            if (macroMode || selectedMode == "Panorama" || selectedMode == "Portrait stack" || selectedMode == "Portrait HDR") showIdleStatus()
            drainPendingCapture()
        } catch(e: Exception) { capture = null; videoCapture = null; pendingCapture = false; status.text = "Camera unavailable: ${e.localizedMessage}" }
    }
    private fun toggleRecording() {
        if (recoveringEdit) { toast("Waiting for photo recovery"); return }
        if (recordingActive) { recordButton.isEnabled = false; recording?.stop(); return }
        if (isCapturing || photosInFlight > 0) { toast("Please wait for the photo to finish"); return }
        if (videoAudio && ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { microphonePermission.launch(Manifest.permission.RECORD_AUDIO); return }
        startRecording()
    }
    private fun startRecording() {
        if (recordingActive || isCapturing || isFinishing || isDestroyed) return
        try {
            if (videoNeedsRebind) {
                val p = provider ?: return; p.unbindAll()
                val pv = Preview.Builder().setTargetRotation(preview.display.rotation).build().also { it.setSurfaceProvider(preview.surfaceProvider) }
                val keepZoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
                val video = buildVideoCapture(); camera = p.bindToLifecycle(this,cameraSelector(),pv,video); videoCapture = video
                if (keepZoom > 1.01f) camera?.cameraControl?.setZoomRatio(keepZoom)
                qualityIndicator.setTextColor(0xFFB0B7BC.toInt()); qualityIndicator.contentDescription = "Photo quality unavailable during recording"
            }
            val video = videoCapture ?: throw IllegalStateException("Video is unavailable")
            val name = "SmartCam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".mp4"
            val values = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME,name); put(MediaStore.Video.Media.MIME_TYPE,"video/mp4"); put(MediaStore.Video.Media.RELATIVE_PATH,"Movies/Smart Cam") }
            val output = MediaStoreOutputOptions.Builder(contentResolver,MediaStore.Video.Media.EXTERNAL_CONTENT_URI).setContentValues(values).build()
            var pending = video.output.prepareRecording(this,output)
            if (videoAudio) pending = pending.withAudioEnabled()
            recordingActive = true; setShutterAlpha(.4f); recordButton.text = "■"; recordButton.contentDescription = "Stop video recording"
            recording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
                when (event) {
                    is VideoRecordEvent.Start -> { recordButton.isEnabled = true; status.text = "Recording 00:00" }
                    is VideoRecordEvent.Status -> { val seconds = event.recordingStats.recordedDurationNanos / 1_000_000_000L; status.text = "Recording %02d:%02d".format(Locale.US, seconds / 60, seconds % 60) }
                    is VideoRecordEvent.Finalize -> {
                        recording = null; recordingActive = false; recordButton.isEnabled = true; recordButton.text = "●"; recordButton.contentDescription = "Start video recording"; setShutterAlpha(1f)
                        if (event.hasError()) toast("Video recording failed") else {
                            val uri = event.outputResults.outputUri
                            if (uri != android.net.Uri.EMPTY) {
                                getPreferences(MODE_PRIVATE).edit().putString("lastMedia", uri.toString()).putBoolean("lastMediaVideo", true).apply()
                                toast("Video saved · tap gallery to play")
                            } else toast("Video saved, but its location is unavailable")
                        }; status.text = "$photoType · Tap to focus"
                        if (event.outputResults.outputUri != android.net.Uri.EMPTY && !event.hasError()) refreshGalleryThumb(event.outputResults.outputUri)
                        if (videoNeedsRebind && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) { restoredZoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f; bindCamera() }
                    }
                }
            }
        } catch (e: Exception) { recordingActive = false; recording = null; recordButton.isEnabled = true; recordButton.text = "●"; setShutterAlpha(1f); toast("Video unavailable: ${e.localizedMessage}"); if (videoNeedsRebind) bindCamera() }
    }
    private fun updateModeLabel() { if (::modeButton.isInitialized) modeButton.text = if (selectedMode == "Auto") { if (photoType == "Auto") "Auto ▾" else "Auto · $photoType ▾" } else "$photoType ▾" }
    private fun showModePicker() { if (stackBusy) { toast("Wait for the stack capture to finish"); return }; val modes = arrayOf("Auto", "Portrait HDR", "Portrait stack", "Ultra", "Document", "Macro", "Panorama", "Portrait", "Nature", "Pet"); android.app.AlertDialog.Builder(this).setTitle("Photo mode").setSingleChoiceItems(modes, modes.indexOf(selectedMode)) { dialog, which -> val oldMode = selectedMode; selectedMode = modes[which]; photoType = if (selectedMode == "Auto") suggestedMode else selectedMode; getPreferences(MODE_PRIVATE).edit().putString("photoType", selectedMode).apply(); pendingCount = 0; applyPreset(); updateModeLabel(); dialog.dismiss(); if (oldMode != selectedMode) { updateDocumentUi(); if (oldMode == "Panorama") resetPanorama(); if ((oldMode in cameraModes || selectedMode in cameraModes) && !recordingActive) bindCamera(); if (oldMode == "Document" && DocScanner.sessionPages(this).isNotEmpty()) openDocumentReview(); showIdleStatus() } }.setNegativeButton("Cancel", null).show() }
    private fun sceneFromLabels(labels: List<String>): String { val names = labels.map { it.lowercase(Locale.US) }.toSet(); fun has(vararg words: String): Boolean { return words.any { it in names } }
        return when { has("dog", "cat", "pet", "puppy", "kitten", "animal", "mammal") -> "Pet"; has("document", "text", "paper", "book", "handwriting") -> "Document"; has("tree", "plant", "flower", "landscape", "nature", "sky", "mountain", "forest", "water", "outdoor") -> "Nature"; else -> "Auto" } }
    private fun acceptScene(candidate: String) { if (candidate == pendingMode) pendingCount++ else { pendingMode = candidate; pendingCount = 1 }; if (pendingCount >= 2 && candidate != suggestedMode) { suggestedMode = candidate; if (selectedMode == "Auto" && !isCapturing) { photoType = candidate; applyPreset(); updateModeLabel() } } }
    private fun setLevelIndicator(level: Boolean?) {
        if (!::levelIndicator.isInitialized) return
        levelIndicator.setTextColor(when (level) { true -> 0xFF65E896.toInt(); false -> Color.WHITE; null -> 0xFFB0B7BC.toInt() })
        levelIndicator.contentDescription = when (level) { true -> "Camera is level"; false -> "Camera is tilted"; null -> "Camera level unavailable" }
    }
    private fun assessFrame(image: ImageProxy): Pair<Int, String> {
        val plane = image.planes[0]; val buffer = plane.buffer; val width = image.width; val height = image.height
        val stride = plane.rowStride; val pixel = plane.pixelStride; val limit = buffer.limit()
        if (width < 16 || height < 16) return 0xFFB0B7BC.toInt() to "Photo quality: measuring"
        var sum = 0.0; var sumSquares = 0.0; var sharpness = 0.0; var clipped = 0; var count = 0
        val step = maxOf(4, minOf(width, height) / 80)
        var y = step
        while (y < height - step) { var x = step
            while (x < width - step) {
                val i = y * stride + x * pixel
                if (i + stride < limit && i - stride >= 0 && i + pixel < limit && i - pixel >= 0) {
                    fun sample(offset: Int) = buffer.get(offset).toInt() and 255
                    val v = sample(i); val laplace = 4*v - sample(i-pixel) - sample(i+pixel) - sample(i-stride) - sample(i+stride)
                    sum += v; sumSquares += v*v; sharpness += kotlin.math.abs(laplace); if (v <= 8 || v >= 247) clipped++; count++
                }; x += step
            }; y += step
        }
        if (count == 0) return 0xFFB0B7BC.toInt() to "Photo quality: measuring"
        val average = sum/count; val contrast = kotlin.math.sqrt((sumSquares/count - average*average).coerceAtLeast(0.0)); val detail = sharpness/count
        return when {
            average < 40 -> 0xFFFF6666.toInt() to "Photo may be underexposed"
            average > 220 || clipped.toDouble()/count > .65 -> 0xFFFF6666.toInt() to "Photo may be overexposed"
            contrast < 7 -> 0xFFB0B7BC.toInt() to "Sharpness cannot be judged in a low-detail scene"
            detail < 2.5 -> 0xFFFF6666.toInt() to "Photo may be blurry"
            else -> 0xFF65E896.toInt() to "Exposure and sharpness look good"
        }
    }
    @androidx.camera.core.ExperimentalGetImage
    private fun analyze(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if (selectedMode == "Document" && now - lastDocDetect >= 120) { lastDocDetect = now; try { detectDocument(image) } catch (_: Exception) { } }
        if (now - lastQualityAnalysis >= 500) {
            lastQualityAnalysis = now
            val quality = try { assessFrame(image) } catch (_: Exception) { 0xFFB0B7BC.toInt() to "Photo quality: unavailable" }
            main.post { if (!isDestroyed) { qualityIndicator.setTextColor(quality.first); qualityIndicator.contentDescription = quality.second } }
        }
        if (!aiEnabled || now - lastAnalysis < 1200) { image.close(); return }; lastAnalysis = now
        val media = image.image ?: run { image.close(); return }
        val input = InputImage.fromMediaImage(media, image.imageInfo.rotationDegrees)
        try {
            detector.process(input).addOnSuccessListener { faces ->
                if (faces.isNotEmpty()) { if (selectedMode == "Auto") acceptScene("Portrait"); if (!recordingActive && selectedMode !in setOf("Macro", "Panorama", "Document", "Ultra", "Portrait stack", "Portrait HDR") && SystemClock.elapsedRealtime() > statusHold) status.text = "Face detected · Tap to focus"; image.close() }
                else { labeler.process(input).addOnSuccessListener { labels -> if (selectedMode == "Auto") acceptScene(if (AnimalFinder.nameOf(labels) != null) "Pet" else sceneFromLabels(labels.map { it.text })); if (!recordingActive) { val animal = AnimalFinder.nameOf(labels); if (animal != null && selectedMode !in setOf("Macro", "Panorama", "Document", "Ultra", "Portrait stack", "Portrait HDR") && SystemClock.elapsedRealtime() > statusHold) status.text = "$animal detected · Tap to focus" else showIdleStatus() } }.addOnFailureListener { if (!recordingActive) showIdleStatus() }.addOnCompleteListener { image.close() } }
            }.addOnFailureListener { image.close() }
        } catch (_: Exception) { image.close() }
    }
    private fun switchCamera() { if (recordingActive) { toast("Stop recording to switch camera"); return }; val p = provider ?: return; val target = if(facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK; val selector = CameraSelector.Builder().requireLensFacing(target).build(); if(!p.hasCamera(selector)) { toast("Camera unavailable"); return }; facing = target; lensId = null; bindCamera() }
    private fun cameraReady(): Boolean = !zoomPending && !recoveringEdit && !recordingActive && !isCapturing && capture != null && camera?.cameraInfo?.cameraState?.value?.type == androidx.camera.core.CameraState.Type.OPEN && preview.previewStreamState.value == PreviewView.StreamState.STREAMING && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
    private var pressNs = 0L
    private var lastShutterLag = "no photo yet"
    private fun shutterLog(step: String) { android.util.Log.d("ShutterTiming", "$step +${(SystemClock.elapsedRealtimeNanos() - pressNs) / 1_000_000} ms") }
    private fun requestCapture() {
        pressNs = SystemClock.elapsedRealtimeNanos(); shutterLog("press ready=${cameraReady()} zoomPending=$zoomPending capturing=$isCapturing recovering=$recoveringEdit cam=${camera?.cameraInfo?.cameraState?.value?.type} stream=${preview.previewStreamState.value} raw=$rawCaptureEnabled")
        dismissCapturePreview()
        if (recordingActive) { toast("Stop recording to take a photo"); return }
        if (pendingCapture) { toast("Photo already waiting for camera"); return }
        pendingCapture = true
        if (!cameraReady()) toast(if (zoomPending) "Photo queued — applying zoom" else "Photo queued — waiting for camera")
        drainPendingCapture()
    }
    private fun drainPendingCapture() {
        if (!pendingCapture || !cameraReady() || isFinishing || isDestroyed) return
        pendingCapture = false
        if (timerSeconds == 0) { takePhoto(); return }
        val countdownSeconds = timerSeconds
        timerSeconds = 0; updateTimerButton()
        isCapturing = true; val generation = ++captureGeneration
        val countdown = TextView(this).apply { gravity = Gravity.CENTER; textSize = 96f; setTextColor(Color.WHITE); typeface = Typeface.create("sans-serif-medium", Typeface.BOLD); setShadowLayer(dp(6).toFloat(),0f,dp(2).toFloat(),Color.BLACK); contentDescription = "Self timer countdown" }
        countdownView = countdown; cameraRoot.addView(countdown, FrameLayout.LayoutParams(-1, -1)); countdown.isClickable = false
        fun tick(left: Int) {
            if (generation != captureGeneration || isFinishing || isDestroyed) return
            if (left == 0) { countdown.animate().cancel(); cameraRoot.removeView(countdown); countdownView = null; isCapturing = false; setShutterText("●"); if (cameraReady()) takePhoto() else { pendingCapture = true; drainPendingCapture() } }
            else { countdown.animate().cancel(); countdown.text = left.toString(); countdown.alpha = 1f; countdown.scaleX = 1f; countdown.scaleY = 1f; countdown.animate().alpha(0f).scaleX(1.25f).scaleY(1.25f).setDuration(850).start(); setShutterText(left.toString()); main.postDelayed({ tick(left-1) },1000) }
        }
        tick(countdownSeconds)
    }
    private fun takePhoto() {
        val shot = capture ?: return
        if (selectedMode == "Document") { if (!isCapturing) takeDocumentPage(shot); return }
        if (selectedMode == "Panorama") { takePanoramaShot(shot); return }
        if (selectedMode == "Ultra") { takeUltraBurst(shot); return }
        if (selectedMode == "Portrait stack") { takePortraitStack(shot); return }
        if (selectedMode == "Portrait HDR") { takePortraitStack(shot, hdr = true); return }
        val sequence = beginPhoto()
        val raw = rawCaptureEnabled
        val useHeic = photoFormat == "HEIC"
        lookLocation()?.let { updateLookLocation(it) }
        val capturedLook = currentLook()
        val capturedStrength = if (aiEnabled && !raw) beautyStrength else 0
        val capturedFaceLight = autoFaceLight
        val capturedAnimals = if (aiEnabled && !raw) animalStrength else 0
        photosInFlight++
        val name = "SmartCam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis())
        val metadata = ImageCapture.Metadata().apply { location = currentLocation() }
        fun output(extension: String, mime: String): ImageCapture.OutputFileOptions {
            val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "$name.$extension"); put(MediaStore.Images.Media.MIME_TYPE, mime); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Smart Cam") }
            return ImageCapture.OutputFileOptions.Builder(contentResolver, MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values).setMetadata(metadata).build()
        }
        val jpegOutput = output("jpg", "image/jpeg")
        var jpeg: android.net.Uri? = null; var dng: android.net.Uri? = null; var completed = false; var zoomChecked = false
        val requestedZoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
        val zoomProbe = stillZoom.arm()
        fun complete(uri: android.net.Uri, rawUri: android.net.Uri?) {
            if (completed) return
            completed = true
            val needsRender = capturedLook != PhotoLook() || useHeic
            if (capturedStrength > 0 || capturedAnimals > 0 || needsRender || capturedFaceLight) {
                status.text = "Finishing photo…"
                beautyExecutor.execute {
                    val beautyOk = capturedStrength == 0 || beautifyPhoto(uri, capturedStrength)
                    val faceLightOk = !capturedFaceLight || brightenBacklitFaces(uri)
                    val animalsOk = capturedAnimals == 0 || beautifyAnimals(uri, capturedAnimals)
                    val preferred = if (needsRender) exportReview(uri, capturedLook, useHeic) else uri
                    val heicFailed = useHeic && preferred == null
                    val saved = preferred ?: if (heicFailed && capturedLook != PhotoLook()) exportReview(uri, capturedLook, false) else null
                    val finalUri = saved ?: uri
                    val prefs = getPreferences(MODE_PRIVATE)
                    if (rawUri != null) {
                        val edit = prefs.edit().putString("raw_" + finalUri.lastPathSegment, rawUri.toString()).putString("appliedLook_" + finalUri.lastPathSegment, (if (saved != null) capturedLook else PhotoLook()).json().toString())
                        if (finalUri != uri) edit.putString("source_" + finalUri.lastPathSegment, uri.toString())
                        val mapped = edit.commit()
                        if (mapped && finalUri != uri) hideReviewSource(finalUri, uri)
                    } else if (saved != null && finalUri != uri) {
                        try { contentResolver.delete(uri, null, null) } catch (_: Exception) { }
                    }
                    main.post { if (!isDestroyed) { finishTrackedPhoto(sequence, finalUri); if (saved == null) toast(if (useHeic) "HEIC or color processing failed; original JPEG kept" else "Color processing failed; original JPEG kept") else if (heicFailed) toast("HEIC unavailable; saved JPEG with selected color") else if (!beautyOk) toast("Beauty adjustment could not be completed") else if (!faceLightOk) toast("Face brightening could not be completed") else if (!animalsOk) toast("Animal beautify could not be completed") } }
                }
            } else {
                if (rawUri != null) getPreferences(MODE_PRIVATE).edit().putString("raw_" + uri.lastPathSegment, rawUri.toString()).putString("appliedLook_" + uri.lastPathSegment, capturedLook.json().toString()).apply()
                finishTrackedPhoto(sequence, uri)
            }
        }
        // Some cameras zoom the preview but not the still capture: check the zoom the still really
        // got and crop the saved JPEG to the zoom the user saw (the DNG always stays full sensor).
        fun completeZoomed(uri: android.net.Uri, rawUri: android.net.Uri?) {
            if (zoomChecked) return
            zoomChecked = true
            // The camera has written the file: free the shutter now and finish the photo in the background.
            photosInFlight = maxOf(0, photosInFlight - 1)
            if (requestedZoom <= 1.01f) { complete(uri, rawUri); return }
            beautyExecutor.execute {
                val applied = zoomProbe.await(1500)
                val factor = if (applied == null) 1f else StillZoom.missingFactor(requestedZoom, applied)
                val ok = factor <= 1f || StillZoom.cropCenter(this, uri, factor)
                main.post { if (!isDestroyed) { complete(uri, rawUri); if (!ok) toast("Zoom could not be applied to the saved photo") } }
            }
        }
        val callback = object : ImageCapture.OnImageSavedCallback {
            override fun onCaptureStarted() { shutterLog("captureStarted") }
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                if (zoomProbe.sensorTimestampNs > 0) lastShutterLag = "frame ${(zoomProbe.sensorTimestampNs - pressNs) / 1_000_000} ms after press, saved ${(SystemClock.elapsedRealtimeNanos() - pressNs) / 1_000_000} ms, ${if (raw) "RAW + JPEG" else "JPEG"}"
                shutterLog("imageSaved frameAt=${if (zoomProbe.sensorTimestampNs > 0) (zoomProbe.sensorTimestampNs - pressNs) / 1_000_000 else "?"} ms")
                val uri = result.savedUri
                if (uri == null) { photosInFlight = maxOf(0, photosInFlight - 1); finishTrackedPhoto(sequence, null); toast("Photo could not be saved"); return }
                if (!raw || result.imageFormat != android.graphics.ImageFormat.RAW_SENSOR) showCapturedFrame(sequence, ImageDecoder.createSource(contentResolver, uri))
                if (!raw) { completeZoomed(uri, null); return }
                if (result.imageFormat == android.graphics.ImageFormat.RAW_SENSOR) dng = uri else jpeg = uri
                if (jpeg != null && dng != null) completeZoomed(jpeg!!, dng)
            }
            override fun onError(e: ImageCaptureException) {
                if (jpeg != null) completeZoomed(jpeg!!, dng) else { photosInFlight = maxOf(0, photosInFlight - 1); finishTrackedPhoto(sequence, null) }
                toast("Capture incomplete: ${e.message}")
            }
        }
        vibrateShutter(); shutterLog("takePicture")
        if (raw) shot.takePicture(output("dng", "image/x-adobe-dng"), jpegOutput, ContextCompat.getMainExecutor(this), callback)
        else shot.takePicture(jpegOutput, ContextCompat.getMainExecutor(this), callback)
        shutterFeedback()
    }
    private fun finishPhoto(uri: android.net.Uri) { lastPhoto = uri; refreshGalleryThumb(uri); getPreferences(MODE_PRIVATE).edit().putString("lastPhoto", uri.toString()).putString("lastMedia", uri.toString()).putBoolean("lastMediaVideo", false).apply(); if (status.text == "Finishing photo…") status.text = "$photoType · Tap to focus"; if (pendingCapture) drainPendingCapture() }
    private fun convertPhotoToHeic(jpegUri: android.net.Uri): android.net.Uri? {
        var source: java.io.File? = null; var encoded: java.io.File? = null; var result: android.net.Uri? = null
        try {
            source = java.io.File.createTempFile("heic-source-", ".jpg", cacheDir)
            contentResolver.openInputStream(jpegUri)!!.use { input -> source.outputStream().use { input.copyTo(it) } }
            encoded = java.io.File.createTempFile("heic-output-", ".heic", cacheDir)
            if (!HeicEncoder.encode(source,encoded)) return null
            val name = "SmartCam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(System.currentTimeMillis()) + ".heic"
            val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME,name); put(MediaStore.Images.Media.MIME_TYPE,"image/heic"); put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Smart Cam"); put(MediaStore.Images.Media.IS_PENDING,1) }
            result = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values) ?: return null
            contentResolver.openOutputStream(result,"w")!!.use { out -> encoded.inputStream().use { it.copyTo(out) } }
            contentResolver.openInputStream(result)!!.use { if (it.read() < 0) throw java.io.IOException("Empty HEIC") }
            contentResolver.update(result,ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) },null,null)
            getPreferences(MODE_PRIVATE).edit().putString("lastPhoto",result.toString()).putString("lastMedia",result.toString()).putBoolean("lastMediaVideo",false).commit()
            try { contentResolver.delete(jpegUri,null,null) } catch (_: Exception) { }
            return result
        } catch (_: Exception) { result?.let { try { contentResolver.delete(it,null,null) } catch (_: Exception) { } }; return null }
        finally { source?.delete(); encoded?.delete() }
    }
    private fun brightenBacklitFaces(uri: android.net.Uri): Boolean {
        var bitmap: Bitmap? = null; var temp: java.io.File? = null
        try {
            val faces = Tasks.await(beautyDetector.process(InputImage.fromFilePath(this, uri)))
            if (faces.isEmpty()) return true
            val exif = contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
            bitmap = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                val runtime = Runtime.getRuntime(); val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                if (info.size.width.toLong() * info.size.height * 5L > available * 3L / 4L) throw IllegalStateException("Photo is too large for face brightening")
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; decoder.isMutableRequired = true
            }
            if (!FaceLight.apply(bitmap, faces.map { it.boundingBox })) return true
            val file = java.io.File.createTempFile("face-light-", ".jpg", cacheDir); temp = file
            if (!file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 97, it) }) return false
            ExifInterface(file.absolutePath).apply {
                for (tag in listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE)) exif.getAttribute(tag)?.let { setAttribute(tag, it) }
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString()); saveAttributes()
            }
            val saved = EditRecovery.replace(applicationContext, uri, file)
            if (!saved && !EditRecovery.recover(applicationContext)) recoveringEdit = true
            return saved
        } catch (_: Exception) { return false } catch (_: OutOfMemoryError) { return false }
        finally { bitmap?.recycle(); temp?.delete() }
    }
    /** Clearer fur, richer colour and brighter eyes on animals; people in the same photo are left alone. */
    private fun beautifyAnimals(uri: android.net.Uri, strength: Int): Boolean {
        var bitmap: Bitmap? = null; var temp: java.io.File? = null
        try {
            // Look for animals on a small copy first: most photos have none and need no full-size work.
            val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > 1600) decoder.setTargetSize(maxOf(1, (info.size.width * 1600L / longest).toInt()), maxOf(1, (info.size.height * 1600L / longest).toInt()))
            }
            val smallWidth = small.width
            val people: List<Rect>; val animals: List<AnimalFinder.Animal>
            try {
                people = Tasks.await(beautyDetector.process(InputImage.fromBitmap(small, 0))).map { it.boundingBox }.filter { !AnimalFinder.isAnimal(small, it) }
                animals = AnimalFinder.find(small, people)
            } finally { small.recycle() }
            if (animals.isEmpty()) return true
            val photo = ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                val runtime = Runtime.getRuntime(); val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                if (info.size.width.toLong() * info.size.height * 5L > available * 3L / 4L) throw IllegalStateException("Photo is too large for animal beautify")
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; decoder.isMutableRequired = true
            }
            bitmap = photo
            val k = photo.width.toFloat() / smallWidth
            fun px(v: Int, limit: Int) = (v * k).roundToInt().coerceIn(0, limit)
            val keep = people.map { floatArrayOf(it.left * k, it.top * k, it.right * k, it.bottom * k) }
            for (a in animals) AnimalBeauty.apply(px(a.body.left, photo.width), px(a.body.top, photo.height), px(a.body.right, photo.width), px(a.body.bottom, photo.height), a.eyes.map { AnimalBeauty.Eye(it.x * k, it.y * k, it.r * k) }, keep, strength,
                { x, y, w, h -> IntArray(w * h).also { photo.getPixels(it, 0, w, x, y, w, h) } }, { x, y, w, h, px -> photo.setPixels(px, 0, w, x, y, w, h) })
            val file = java.io.File.createTempFile("animal-", ".jpg", cacheDir); temp = file
            if (!file.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 97, it) }) return false
            // The decoded photo is already upright. Orientation is reset after the other details are copied.
            val exif = contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
            ExifInterface(file.absolutePath).apply {
                for (tag in listOf(ExifInterface.TAG_SOFTWARE, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE)) exif.getAttribute(tag)?.let { setAttribute(tag, it) }
                setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString()); saveAttributes()
            }
            val saved = EditRecovery.replace(applicationContext, uri, file)
            if (!saved && !EditRecovery.recover(applicationContext)) recoveringEdit = true
            return saved
        } catch (e: Exception) { android.util.Log.w("AnimalBeauty", "failed", e); return false } catch (_: OutOfMemoryError) { return false }
        finally { bitmap?.recycle(); temp?.delete() }
    }
    private fun beautifyPhoto(uri: android.net.Uri, strength: Int): Boolean {
        var temp: java.io.File? = null
        try {
            val faces = Tasks.await(beautyDetector.process(InputImage.fromFilePath(this, uri)))
            if (faces.isEmpty()) return true
            val originalExif = contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
            val orientation = originalExif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            val runtime = Runtime.getRuntime(); val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight * 12L > available * 3L / 4L) return false
            val raw = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: return false
            val transform = Matrix().apply { when (orientation) {
                ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
                ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
                ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
                ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
                ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
                ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
                ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
            } }
            val source = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, transform, true)
            if (source !== raw) raw.recycle()
            // Smoothing skin and moving eyes is for people only; a pet taken for a person is left to beautifyAnimals.
            val people = faces.filter { !AnimalFinder.isAnimal(source, it.boundingBox) }
            if (people.isEmpty()) { source.recycle(); return true }
            val width = source.width; val height = source.height
            val columns = 160; val rows = 160; val vertices = FloatArray((columns + 1) * (rows + 1) * 2)
            val amount = strength.coerceIn(0, 100) / 100f
            data class Warp(val point: PointF, val radius: Float, val power: Float)
            val warps = mutableListOf<Warp>()
            for (face in people) {
                val size = face.boundingBox.width().toFloat()
                fun landmark(type: Int) = face.getLandmark(type)?.position
                landmark(FaceLandmark.LEFT_EYE)?.let { warps.add(Warp(it, size * .18f, .22f * amount)) }
                landmark(FaceLandmark.RIGHT_EYE)?.let { warps.add(Warp(it, size * .18f, .22f * amount)) }
                landmark(FaceLandmark.NOSE_BASE)?.let { warps.add(Warp(it, size * .22f, -.18f * amount)) }
                val left = landmark(FaceLandmark.MOUTH_LEFT); val right = landmark(FaceLandmark.MOUTH_RIGHT)
                if (left != null && right != null) warps.add(Warp(PointF((left.x + right.x) / 2, (left.y + right.y) / 2), size * .22f, .12f * amount))
            }
            if (warps.isEmpty()) { source.recycle(); return true }
            var index = 0
            for (row in 0..rows) for (col in 0..columns) {
                val x = col * width.toFloat() / columns; val y = row * height.toFloat() / rows
                var dx = 0f; var dy = 0f
                for (warp in warps) { val xx = x - warp.point.x; val yy = y - warp.point.y; val distance = kotlin.math.sqrt(xx * xx + yy * yy); if (distance < warp.radius && warp.radius > 0) { val falloff = 1f - distance / warp.radius; val shift = warp.power * falloff * falloff; dx += xx * shift; dy += yy * shift } }
                vertices[index++] = x + dx; vertices[index++] = y + dy
            }
            val result = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val resultCanvas = Canvas(result)
            resultCanvas.drawBitmapMesh(source, columns, rows, vertices, 0, null, 0, null)
            source.recycle()
            for (face in people) {
                val box = face.boundingBox
                val left = box.left.coerceIn(0, width - 1); val top = box.top.coerceIn(0, height - 1)
                val right = box.right.coerceIn(left + 1, width); val bottom = box.bottom.coerceIn(top + 1, height)
                val fw = right - left; val fh = bottom - top
                if (fw < 20 || fh < 20) continue
                val crop = Bitmap.createBitmap(result, left, top, fw, fh)
                val softened = Bitmap.createScaledBitmap(crop, maxOf(2, fw / 28), maxOf(2, fh / 28), true)
                val facePath = Path().apply { addOval(RectF(left + fw * .10f, top + fh * .08f, right - fw * .10f, bottom - fh * .04f), Path.Direction.CW) }
                resultCanvas.save(); resultCanvas.clipPath(facePath)
                for (type in listOf(FaceLandmark.LEFT_EYE, FaceLandmark.RIGHT_EYE, FaceLandmark.NOSE_BASE, FaceLandmark.MOUTH_LEFT, FaceLandmark.MOUTH_RIGHT, FaceLandmark.MOUTH_BOTTOM)) {
                    face.getLandmark(type)?.position?.let { point -> val excluded = Path().apply { addCircle(point.x, point.y, fw * .12f, Path.Direction.CW) }; resultCanvas.clipOutPath(excluded) }
                }
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { alpha = (amount * 90).toInt() }
                resultCanvas.drawBitmap(softened, null, RectF(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat()), paint)
                resultCanvas.restore(); if (softened !== crop) softened.recycle(); crop.recycle()
            }
            temp = java.io.File.createTempFile("beauty-", ".jpg", cacheDir)
            temp.outputStream().use { if (!result.compress(Bitmap.CompressFormat.JPEG, 95, it)) throw java.io.IOException("JPEG encoding failed") }
            result.recycle()
            val newExif = ExifInterface(temp.absolutePath)
            val tags = listOf(ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE)
            for (tag in tags) originalExif.getAttribute(tag)?.let { newExif.setAttribute(tag, it) }
            newExif.setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString()); newExif.saveAttributes()
            val saved = EditRecovery.replace(applicationContext, uri, temp)
            if (!saved && !EditRecovery.recover(applicationContext)) recoveringEdit = true
            return saved
        } catch (_: Exception) { return false } catch (_: OutOfMemoryError) { return false } finally { temp?.delete() }
    }
    private fun colorPortrait(uri: android.net.Uri, style: String): Boolean {
        var temp: java.io.File? = null
        var bitmap: Bitmap? = null
        try {
            val exif = contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            val runtime = Runtime.getRuntime()
            val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight * 8L > available * 3L / 4L) return false
            bitmap = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: return false
            val output = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
            try {
                // Gentle color grading, preserving neutral tones and avoiding a strong orange cast.
                val matrix = if (style == "iPhone") floatArrayOf(
                    1.025f, 0f, 0f, 0f, 1f, 0f, 1.01f, 0f, 0f, 1f,
                    0f, 0f, .99f, 0f, 2f, 0f, 0f, 0f, 1f, 0f
                ) else floatArrayOf(
                    1.035f, -.012f, -.012f, 0f, 0f, -.008f, 1.025f, -.008f, 0f, 0f,
                    -.008f, -.008f, 1.035f, 0f, 1f, 0f, 0f, 0f, 1f, 0f
                )
                val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = android.graphics.ColorMatrixColorFilter(matrix) }
                Canvas(output).drawBitmap(bitmap, 0f, 0f, paint)
                temp = java.io.File.createTempFile("portrait-color-", ".jpg", cacheDir)
                temp.outputStream().use { if (!output.compress(Bitmap.CompressFormat.JPEG, 97, it)) throw java.io.IOException("JPEG encoding failed") }
            } finally { output.recycle() }
            val newExif = ExifInterface(temp.absolutePath)
            val tags = listOf(ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE)
            for (tag in tags) exif.getAttribute(tag)?.let { newExif.setAttribute(tag, it) }
            newExif.saveAttributes()
            val saved = EditRecovery.replace(applicationContext, uri, temp)
            if (!saved && !EditRecovery.recover(applicationContext)) recoveringEdit = true
            return saved
        } catch (_: Exception) { return false } catch (_: OutOfMemoryError) { return false } finally { bitmap?.recycle(); temp?.delete() }
    }
    private fun loadDisplayImage(uri: android.net.Uri, view: ImageView, onReady: (() -> Unit)? = null) {
        displayExecutor.execute {
            val bitmap = try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver,uri)) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val size = info.size; val longest = maxOf(size.width,size.height)
                if (longest > 2048) { val ratio = 2048f / longest; decoder.setTargetSize(maxOf(1,(size.width*ratio).toInt()),maxOf(1,(size.height*ratio).toInt())) }
            } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            main.post { if (!isDestroyed && view.isAttachedToWindow) { if (bitmap != null) { view.setImageBitmap(bitmap); onReady?.invoke() } else toast("Could not load photo") } }
        }
    }
    private var captureOverlay: View? = null
    private fun dismissCapturePreview() { captureOverlay?.let { (it.parent as? android.view.ViewGroup)?.removeView(it) }; captureOverlay = null }
    private fun showCapturePreview(uri: android.net.Uri, onTap: (() -> Unit)? = null) {
        dismissCapturePreview()
        val overlay = ImageView(this).apply { setBackgroundColor(Color.BLACK); scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "Tap photo to review" }
        overlay.setOnClickListener { dismissCapturePreview(); if (onTap != null) onTap() else openGallery(reviewUri = uri) }
        captureOverlay = overlay
        cameraRoot.addView(overlay, 1, FrameLayout.LayoutParams(-1, -1))
        main.postDelayed({ if (captureOverlay === overlay) dismissCapturePreview() }, 1500L)
        loadDisplayImage(uri, overlay) { main.postDelayed({ if (captureOverlay === overlay) dismissCapturePreview() }, 500L) }
    }
    // ---------------- Lenses and zoom ----------------
    private fun zoomLabel(z: Float) = if (z < 1f || kotlin.math.abs(z - z.roundToInt()) > 0.05f) String.format(Locale.US, "%.1f×", z) else "${z.roundToInt()}×"
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun idOf(info: CameraInfo): String? = try { Camera2CameraInfo.from(info).cameraId } catch (_: Exception) { null }
    /** The chosen camera for this side, or the phone's default one. */
    private fun cameraSelector(): CameraSelector {
        val id = lensId
        val b = CameraSelector.Builder().requireLensFacing(facing)
        if (id != null) b.addCameraFilter { infos -> infos.filter { idOf(it) == id }.ifEmpty { infos } }
        return b.build()
    }
    /**
     * One button per camera the phone gives apps, labelled by how much it magnifies compared with the
     * main camera (0.6× ultra-wide, 1× main, 3× telephoto…). Zooming in between is on the slider.
     */
    private fun buildLensChips(p: ProcessCameraProvider, c: Camera, z: ZoomState) {
        val infos = p.availableCameraInfos.filter { it.lensFacing == facing }
        val defaultId = try { idOf(p.getCameraInfo(CameraSelector.Builder().requireLensFacing(facing).build())) } catch (_: Exception) { null }
        val lenses = mutableListOf<Lens>()
        for (info in infos) {
            val id = idOf(info); val f = info.intrinsicZoomRatio.takeIf { it > 0f } ?: 1f
            if (lenses.none { kotlin.math.abs(it.factor - f) < 0.08f }) lenses.add(Lens(f, if (id == defaultId) null else id, null))
        }
        currentIntrinsic = c.cameraInfo.intrinsicZoomRatio.takeIf { it > 0f } ?: 1f
        // A multi-camera that reaches its ultra-wide by zooming out below 1×.
        if (lensId == null && z.minZoomRatio < 0.95f && lenses.none { it.factor < 0.95f }) lenses.add(Lens(z.minZoomRatio * currentIntrinsic, null, z.minZoomRatio))
        if (lenses.isEmpty()) lenses.add(Lens(1f, null, null))
        lenses.sortBy { it.factor }
        zoomChips.forEach { rotatingViews.remove(it.second) }; zoomChips.clear(); zoomRow.removeAllViews()
        for (lens in lenses) {
            val name = when { lens.factor < 0.95f -> "Ultra-wide camera"; lens.factor > 1.5f -> "Telephoto camera"; else -> "Main camera" }
            val chip = action(zoomLabel(lens.factor), "$name, ${zoomLabel(lens.factor)}") { chooseLens(lens) }.apply { setPadding(dp(10), dp(4), dp(10), dp(4)); rotation = iconAngle; minWidth = dp(48) }
            zoomRow.addView(chip, LinearLayout.LayoutParams(-2, dp(34)).apply { setMargins(dp(4), 0, dp(4), 0) })
            zoomChips.add(lens to chip); rotatingViews.add(chip)
        }
        zoomSlider.lensFactor = currentIntrinsic; zoomSlider.setRange(z.minZoomRatio, z.maxZoomRatio)
        updateZoomChips(z.zoomRatio)
    }
    private fun chooseLens(lens: Lens) {
        val c = camera ?: return
        when {
            lens.zoom != null -> requestZoom(c, lens.zoom)
            lens.cameraId != lensId -> { if (recordingActive) { toast("Stop recording to change camera"); return }; lensId = lens.cameraId; restoredZoom = 1f; bindCamera() }
            else -> requestZoom(c, 1f)
        }
    }
    /** Lights the lens in use; the slider shows the exact magnification. */
    private fun updateZoomChips(ratio: Float) {
        val virtual = zoomChips.firstOrNull { it.first.zoom != null && ratio <= it.first.zoom!! + 0.05f }
        val active = virtual ?: zoomChips.firstOrNull { it.first.zoom == null && it.first.cameraId == lensId }
        for ((lens, chip) in zoomChips) {
            val on = active?.first === lens
            chip.background = pill(if (on) 0xFFFFD600.toInt() else 0xCC30343F.toInt(), 24f)
            chip.setTextColor(if (on) 0xFF1B1B1B.toInt() else 0xFFF1F1F7.toInt())
        }
        zoomSlider.lensFactor = currentIntrinsic; zoomSlider.setValue(ratio)
    }
    private fun showIdleStatus() { if (SystemClock.elapsedRealtime() > statusHold) status.text = idleStatus() }
    private fun idleStatus(): String = when (selectedMode) { "Ultra" -> if (ultraBusy) status.text.toString() else "Ultra · hold still: 6 shots become one cleaner photo"; "Portrait stack", "Portrait HDR" -> if (stackBusy) status.text.toString() else "$selectedMode · good light · tap face to focus"; "Macro" -> macroHint; "Panorama" -> panoHint(); else -> "Tap to focus" }

    // ---------------- Ultra (burst merge) ----------------
    private fun takeUltraBurst(shot: ImageCapture) {
        if (ultraBusy) { toast("Still merging the last Ultra photo"); return }
        val sequence = beginPhoto()
        ultraBusy = true
        val count = 6; val stamp = System.currentTimeMillis()
        val faceLight = autoFaceLight; val animals = if (aiEnabled) animalStrength else 0
        val files = (0 until count).map { java.io.File(cacheDir, "ultra-$stamp-$it.jpg") }
        val ok = BooleanArray(count); var finished = 0
        lockExposure(true); vibrateShutter(); photosInFlight++
        status.text = "Ultra · hold still…"
        fun one(i: Int, success: Boolean) {
            ok[i] = success; finished++
            if (success && ok.count { it } == 1) showCapturedFrame(sequence, ImageDecoder.createSource(files[i]))
            status.text = "Ultra · hold still · $finished/$count"
            if (finished == count) { photosInFlight = maxOf(0, photosInFlight - 1); lockExposure(false); vibrateShutter(); mergeUltra(files.filterIndexed { k, _ -> ok[k] }, files, sequence, faceLight, animals) }
        }
        for (i in 0 until count) shot.takePicture(ImageCapture.OutputFileOptions.Builder(files[i]).build(), ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) = one(i, true)
            override fun onError(e: ImageCaptureException) = one(i, false)
        })
        shutterFeedback()
    }
    private fun mergeUltra(shots: List<java.io.File>, all: List<java.io.File>, sequence: Long, faceLight: Boolean, animals: Int) {
        status.text = "Merging ${shots.size} shots…"
        beautyExecutor.execute {
            var uri: android.net.Uri? = null; var message: String
            try {
                val r = UltraMerge.merge(shots); message = r.message
                r.bitmap?.let { b ->
                    val tmp = java.io.File(cacheDir, "ultra-out.jpg")
                    tmp.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }; b.recycle()
                    UltraMerge.copyExif(shots[0], tmp)
                    val name = "SmartCam_ultra_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".jpg"
                    val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Smart Cam"); put(MediaStore.Images.Media.IS_PENDING, 1) }
                    contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)?.let { target ->
                        contentResolver.openOutputStream(target, "w")!!.use { out -> tmp.inputStream().use { it.copyTo(out) } }
                        contentResolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null); uri = target
                    }
                    tmp.delete()
                }
            } catch (_: OutOfMemoryError) { message = "Not enough memory to merge the shots" } catch (e: Exception) { message = "Ultra failed: ${e.message}" }
            val faceLightOk = !faceLight || uri == null || brightenBacklitFaces(uri!!)
            if (animals > 0) uri?.let { beautifyAnimals(it, animals) }
            all.forEach { it.delete() }
            main.post {
                if (isDestroyed) return@post
                ultraBusy = false
                val saved = uri
                finishTrackedPhoto(sequence, saved)
                if (saved == null) { toast(message); showIdleStatus() }
                else { statusHold = SystemClock.elapsedRealtime() + 4500; status.text = "$message · saved"; if (!faceLightOk) toast("Face brightening could not be completed") }
            }
        }
    }

    // ---------------- Portrait stack (one tap, several shots, one better portrait) ----------------
    private fun takePortraitHdr(shot: ImageCapture) {
        if (stackBusy) { toast("Wait for the current stack capture"); return }
        val activeCamera = camera ?: return
        val sequence = beginPhoto(); stackBusy = true
        val directory = java.io.File(filesDir, "photo-stacks/" + java.util.UUID.randomUUID())
        if (!directory.mkdirs()) { stackBusy = false; finishTrackedPhoto(sequence, null); toast("Could not create stack storage"); return }
        // Three normal portraits, then darker and brighter frames for the background.
        val files = List(5) { java.io.File(directory, "shot-$it.jpg") }
        val success = BooleanArray(files.size)
        val state = activeCamera.cameraInfo.exposureState
        val originalIndex = state.exposureCompensationIndex
        val step = state.exposureCompensationStep.toDouble()
        val supported = state.isExposureCompensationSupported && step > 0
        val delta = if (supported) maxOf(1, (1.0 / step).roundToInt()) else 0
        val range = state.exposureCompensationRange
        val targets = listOf(originalIndex, originalIndex, originalIndex,
            (originalIndex - delta).coerceIn(range.lower, range.upper), (originalIndex + delta).coerceIn(range.lower, range.upper))
        val canBracket = supported && (targets[3] != originalIndex || targets[4] != originalIndex)
        val metadata = ImageCapture.Metadata().apply { location = currentLocation() }
        lookLocation()?.let { updateLookLocation(it) }
        val look = currentLook(); val strength = if (aiEnabled) beautyStrength else 0; val useHeic = photoFormat == "HEIC"; val faceLight = autoFaceLight; val animals = if (aiEnabled) animalStrength else 0
        val requestedZoom = activeCamera.cameraInfo.zoomState.value?.zoomRatio ?: 1f
        val zoomProbe = stillZoom.arm()
        shot.flashMode = ImageCapture.FLASH_MODE_OFF; exposure.isEnabled = false; photosInFlight++
        vibrateShutter(); shutterFeedback()
        val executor = ContextCompat.getMainExecutor(this)
        fun finished() {
            fun afterRestore() {
                photosInFlight = maxOf(0, photosInFlight - 1); stackBusy = false; shot.flashMode = flash
                exposure.isEnabled = activeCamera.cameraInfo.exposureState.isExposureCompensationSupported
                if (isDestroyed) return
                val neutral = files.take(3).filterIndexed { i, _ -> success[i] }
                val usable = if (neutral.isNotEmpty()) neutral else files.filterIndexed { i, _ -> success[i] }
                val brackets = if (canBracket && neutral.isNotEmpty()) listOfNotNull(files[3].takeIf { success[3] }, files[4].takeIf { success[4] }) else emptyList()
                finishPortraitStack(usable, files, look, strength, useHeic, requestedZoom, zoomProbe, sequence, faceLight, animals, brackets)
            }
            if (supported) {
                val restore = activeCamera.cameraControl.setExposureCompensationIndex(originalIndex)
                restore.addListener({ try { restore.get() } catch (_: Exception) { if (!isDestroyed) toast("Could not restore exposure") }; afterRestore() }, executor)
            } else afterRestore()
        }
        lateinit var next: (Int) -> Unit
        next = { i ->
            if (i >= files.size) finished()
            else if (i >= 3 && (!canBracket || targets[i] == originalIndex)) next(i + 1)
            else {
                status.text = "Portrait HDR · hold still · ${i + 1}/${if (canBracket) 5 else 3}"
                fun captureFrame() {
                    shot.takePicture(ImageCapture.OutputFileOptions.Builder(files[i]).setMetadata(metadata).build(), executor, object : ImageCapture.OnImageSavedCallback {
                        override fun onImageSaved(result: ImageCapture.OutputFileResults) { success[i] = true; if (success.count { it } == 1) showCapturedFrame(sequence, ImageDecoder.createSource(files[i])); next(i + 1) }
                        override fun onError(e: ImageCaptureException) { next(i + 1) }
                    })
                }
                if (i < 3 || !supported) captureFrame()
                else {
                    val change = activeCamera.cameraControl.setExposureCompensationIndex(targets[i])
                    change.addListener({ try { if (change.get() == targets[i]) captureFrame() else next(i + 1) } catch (_: Exception) { next(i + 1) } }, executor)
                }
            }
        }
        next(0)
    }
    private fun takePortraitStack(shot: ImageCapture, hdr: Boolean = false) {
        if (hdr) { takePortraitHdr(shot); return }
        if (stackBusy) { toast("Still finishing the last portrait"); return }
        val sequence = beginPhoto()
        stackBusy = true
        val directory = java.io.File(filesDir, "photo-stacks/" + java.util.UUID.randomUUID().toString())
        if (!directory.mkdirs()) { stackBusy = false; finishTrackedPhoto(sequence, null); toast("Could not create stack storage"); return }
        val files = List(STACK_SHOTS) { java.io.File(directory, "shot-$it.jpg") }
        val ok = BooleanArray(STACK_SHOTS); var finished = 0
        lookLocation()?.let { updateLookLocation(it) }
        val look = currentLook(); val strength = if (aiEnabled) beautyStrength else 0; val useHeic = photoFormat == "HEIC"; val faceLight = autoFaceLight; val animals = if (aiEnabled) animalStrength else 0
        val metadata = ImageCapture.Metadata().apply { location = currentLocation() }
        val requestedZoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
        val zoomProbe = stillZoom.arm()
        // Six flashes in a row make people blink and light every shot differently.
        shot.flashMode = ImageCapture.FLASH_MODE_OFF
        lockExposure(true); vibrateShutter(); photosInFlight++
        status.text = "Portrait stack · hold still…"
        fun one(i: Int, success: Boolean) {
            ok[i] = success; finished++
            if (success && ok.count { it } == 1) showCapturedFrame(sequence, ImageDecoder.createSource(files[i]))
            status.text = "Portrait stack · hold still · $finished/$STACK_SHOTS"
            if (finished < STACK_SHOTS) return
            photosInFlight = maxOf(0, photosInFlight - 1); lockExposure(false); shot.flashMode = flash
            stackBusy = false
            if (isDestroyed) return
            vibrateShutter()
            finishPortraitStack(files.filterIndexed { k, _ -> ok[k] }, files, look, strength, useHeic, requestedZoom, zoomProbe, sequence, faceLight, animals)
        }
        for (i in 0 until STACK_SHOTS) shot.takePicture(ImageCapture.OutputFileOptions.Builder(files[i]).setMetadata(metadata).build(), ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) = one(i, true)
            override fun onError(e: ImageCaptureException) = one(i, false)
        })
        shutterFeedback()
    }
    private fun finishPortraitStack(shots: List<java.io.File>, all: List<java.io.File>, look: PhotoLook, strength: Int, useHeic: Boolean, requestedZoom: Float, zoomProbe: StillZoomProbe.Pending, sequence: Long, faceLight: Boolean, animals: Int, hdrCandidates: List<java.io.File>? = null) {
        if (shots.isEmpty()) { all.firstOrNull()?.parentFile?.deleteRecursively(); stackBusy = false; finishTrackedPhoto(sequence, null); toast("Portrait could not be taken"); showIdleStatus(); return }
        status.text = "Combining ${shots.size} shots…"
        stacksProcessing++; stackProgress.visibility = View.VISIBLE
        beautyExecutor.execute {
            var uri: android.net.Uri? = null; var message = "Portrait could not be saved"
            var faceLightOk = true
            val merged = java.io.File(all[0].parentFile, "merged.jpg")
            try {
                val best: java.io.File
                val combined: Bitmap?
                if (hdrCandidates != null) {
                    best = try { PortraitStacker.best(shots) } catch (_: Exception) { shots.first() } catch (_: OutOfMemoryError) { shots.first() }
                    val hdr = PortraitHdr.combine(best, hdrCandidates)
                    combined = hdr.bitmap; message = hdr.message
                } else {
                    val r = PortraitStacker.stack(shots); best = r.best; combined = r.bitmap
                    message = if (combined == null) "Portrait: best of ${shots.size} shots" else "Portrait: ${r.used} shots combined"
                }
                java.io.File(all[0].parentFile, "best.txt").writeText(best.name)
                var file = best
                combined?.let { b ->
                    val encoded = merged.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 95, it) }; b.recycle()
                    if (encoded) { UltraMerge.copyExif(best, merged, if (hdrCandidates != null) "Smart Cam Portrait HDR" else "Smart Cam Portrait stack"); if (hdrCandidates != null) ExifInterface(merged.absolutePath).apply { setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString()); saveAttributes() }; file = merged }
                    else message = "Could not encode the combination; saved the portrait"
                }
                val saved = insertPhoto(file, "SmartCam_portrait_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg")
                uri = saved
                if (saved != null) {
                    // The same finishing steps as a normal photo: zoom the camera did not apply, beauty, colors and HEIC.
                    if (requestedZoom > 1.01f) zoomProbe.await(1500)?.let { StillZoom.missingFactor(requestedZoom, it) }?.takeIf { it > 1f }?.let { StillZoom.cropCenter(this, saved, it) }
                    if (strength > 0) beautifyPhoto(saved, strength)
                    if (faceLight) faceLightOk = brightenBacklitFaces(saved)
                    if (animals > 0) beautifyAnimals(saved, animals)
                    if (look != PhotoLook() || useHeic) {
                        val styled = exportReview(saved, look, useHeic) ?: if (useHeic && look != PhotoLook()) exportReview(saved, look, false) else null
                        if (styled != null) { uri = styled; try { contentResolver.delete(saved, null, null) } catch (_: Exception) { } }
                    }
                }
                uri?.let { getPreferences(MODE_PRIVATE).edit().putString("stack_" + it.lastPathSegment, all[0].parentFile!!.name).commit() }
                merged.delete()
            } catch (_: OutOfMemoryError) { if (uri == null) message = "Not enough memory to combine the shots" } catch (e: Exception) { if (uri == null) message = "Portrait stack failed: ${e.message}" }
            main.post {
                if (isDestroyed) return@post
                stacksProcessing = (stacksProcessing - 1).coerceAtLeast(0); if (stacksProcessing == 0) stackProgress.visibility = View.GONE
                val saved = uri
                finishTrackedPhoto(sequence, saved)
                if (saved == null) { toast(message); showIdleStatus() }
                else { statusHold = SystemClock.elapsedRealtime() + 4500; status.text = "$message · saved"; if (!faceLightOk) toast("Face brightening could not be completed") }
            }
        }
    }
    /** Adds a finished JPEG to the gallery; nothing half-written stays behind when it fails. */
    private fun insertPhoto(file: java.io.File, name: String): android.net.Uri? {
        val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Smart Cam"); put(MediaStore.Images.Media.IS_PENDING, 1) }
        val target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
        try {
            contentResolver.openOutputStream(target, "w")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            contentResolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return target
        } catch (e: Exception) { try { contentResolver.delete(target, null, null) } catch (_: Exception) { }; throw e }
    }

    /** Frees source shots whose photo no longer exists, and saves a portrait that was interrupted while combining. */
    private fun tidyStacks() {
        val prefs = getPreferences(MODE_PRIVATE)
        val owners = prefs.all.filterKeys { it.startsWith("stack_") }.entries.associate { it.value.toString() to it.key }
        val now = System.currentTimeMillis()
        java.io.File(filesDir, "photo-stacks").listFiles { f -> f.isDirectory }?.forEach { directory ->
            // A stack may still be combining in the background.
            if (now - directory.lastModified() < 10 * 60_000L) return@forEach
            try {
                val owner = owners[directory.name]
                if (owner != null) {
                    java.io.File(directory, "merged.jpg").delete()
                    if (photoIsGone(owner.removePrefix("stack_")) && directory.deleteRecursively()) prefs.edit().remove(owner).commit()
                } else {
                    val shots = directory.listFiles { f -> f.name.matches(Regex("shot-[0-9]+\\.jpg")) && f.length() > 0 }?.sortedBy { it.name }?.filter { f -> val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }; BitmapFactory.decodeFile(f.absolutePath, o); o.outWidth > 0 } ?: emptyList()
                    if (shots.isEmpty()) { directory.deleteRecursively(); return@forEach }
                    val best = java.io.File(directory, "best.txt")
                    val name = try { best.readText().trim() } catch (_: Exception) { "" }
                    val shot = shots.firstOrNull { it.name == name } ?: shots.first()
                    val saved = insertPhoto(shot, "SmartCam_portrait_recovered_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(now) + ".jpg") ?: return@forEach
                    prefs.edit().putString("stack_" + saved.lastPathSegment, directory.name).commit()
                    best.writeText(shot.name)
                    main.post { if (!isDestroyed) { refreshGalleryThumb(); toast("An unfinished portrait was saved to the gallery") } }
                }
            } catch (e: Exception) { android.util.Log.w("SmartCamStack", "tidy failed", e) }
        }
        // Working files of edits that were interrupted.
        cacheDir.listFiles { f -> f.isFile && f.name.endsWith(".jpg") && now - f.lastModified() > 24 * 3_600_000L }?.forEach { it.delete() }
    }
    /** True only when the gallery clearly no longer has the photo; one in the trash still counts as there. */
    private fun photoIsGone(id: String): Boolean {
        val uri = android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, id.toLongOrNull() ?: return false)
        val query = Bundle().apply { if (Build.VERSION.SDK_INT >= 30) putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_INCLUDE) }
        return try { contentResolver.query(uri, arrayOf(MediaStore.Images.Media._ID), query, null)?.use { it.count == 0 } ?: false } catch (_: Exception) { false }
    }
    private fun stackDirectory(uri: android.net.Uri): java.io.File? {
        val id = getPreferences(MODE_PRIVATE).getString("stack_" + uri.lastPathSegment, null) ?: return null
        if (!id.matches(Regex("[a-f0-9-]{36}"))) return null
        return java.io.File(filesDir, "photo-stacks/$id").takeIf { it.isDirectory }
    }
    private fun finishStackChoice(uri: android.net.Uri, directory: java.io.File) {
        android.app.AlertDialog.Builder(this).setTitle("Delete temporary stack photos?")
            .setMessage("Your saved photo will stay in the gallery. Delete the source shots to free space, or keep them for more edits.")
            .setNegativeButton("Keep shots", null)
            .setPositiveButton("Delete shots") { _, _ ->
                if (directory.deleteRecursively()) {
                    getPreferences(MODE_PRIVATE).edit().remove("stack_" + uri.lastPathSegment).apply()
                    toast("Temporary stack photos deleted")
                } else toast("Could not delete all temporary photos")
            }.show()
    }
    private fun compareStackShots(uri: android.net.Uri, directory: java.io.File) {
        val shots = directory.listFiles { f -> f.name.matches(Regex("shot-[0-9]+\\.jpg")) && f.length() > 0 }?.sortedBy { it.name } ?: emptyList()
        if (shots.isEmpty()) { toast("No source shots available"); return }
        val bestName = try { java.io.File(directory, "best.txt").readText().trim() } catch (_: Exception) { "" }
        var index = shots.indexOfFirst { it.name == bestName }.coerceAtLeast(0)
        closePhotoViewer()
        val viewer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); isClickable = true }
        val header = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        header.addView(action("Back", "Back to stack photo") { closePhotoViewer(); openGallery(reviewUri = uri) })
        val label = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER }
        header.addView(label, LinearLayout.LayoutParams(0, -2, 1f)); viewer.addView(header)
        val picture = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "Source photo; double tap to zoom" }
        viewer.addView(picture, LinearLayout.LayoutParams(-1, 0, 1f))
        val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true
            override fun onDoubleTap(e: MotionEvent): Boolean { val zoom = if (picture.scaleX > 1f) 1f else 2.5f; picture.pivotX = e.x; picture.pivotY = e.y; picture.scaleX = zoom; picture.scaleY = zoom; return true }
        })
        picture.setOnTouchListener { _, event -> gestures.onTouchEvent(event); true }
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val previous = action("◀", "Previous source photo") { }
        val next = action("▶", "Next source photo") { }
        val edit = action("Brush", "Brush from other source photos") { }
        val save = action("Save shot", "Save this original photo") { }
        for (button in listOf(previous, next, edit, save)) row.addView(button, LinearLayout.LayoutParams(0, dp(52), 1f))
        viewer.addView(row)
        viewer.addView(TextView(this).apply { text = "Compare faces · double tap photo to zoom"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; textSize = 12f; setPadding(0, dp(4), 0, dp(8)) })
        photoViewer = viewer; cameraRoot.addView(viewer, FrameLayout.LayoutParams(-1, -1))
        var generation = 0
        fun showShot() {
            val selected = shots[index]; val request = ++generation
            label.text = "Shot ${index + 1} / ${shots.size}" + if (selected.name == bestName) " · suggested" else ""
            picture.scaleX = 1f; picture.scaleY = 1f; picture.setImageDrawable(null)
            previous.isEnabled = index > 0; next.isEnabled = index < shots.lastIndex
            displayExecutor.execute {
                val bitmap = try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(selected)) { decoder, info, _ -> decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; val n = maxOf(info.size.width, info.size.height); if (n > 2048) decoder.setTargetSize(maxOf(1, info.size.width * 2048 / n), maxOf(1, info.size.height * 2048 / n)) } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                main.post { if (photoViewer === viewer && generation == request && bitmap != null) picture.setImageBitmap(bitmap) else bitmap?.recycle() }
            }
        }
        previous.setOnClickListener { if (index > 0) { index--; showShot() } }
        next.setOnClickListener { if (index < shots.lastIndex) { index++; showShot() } }
        edit.setOnClickListener { if (shots.size < 2) toast("At least two shots are needed") else openStackEditor(uri, directory, shots[index]) }
        save.setOnClickListener {
            val selected = shots[index]; save.isEnabled = false
            beautyExecutor.execute {
                val saved = try { insertPhoto(selected, "SmartCam_stack_shot_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg") } catch (_: Exception) { null }
                main.post { if (!isDestroyed) { if (saved == null) { save.isEnabled = true; toast("Could not save shot") } else { finishPhoto(saved); closePhotoViewer(); openGallery(reviewUri = saved); finishStackChoice(uri, directory) } } }
            }
        }
        showShot()
    }
    private fun openStackEditor(uri: android.net.Uri, directory: java.io.File, chosenBase: java.io.File? = null) {
        val shots = directory.listFiles { f -> f.name.matches(Regex("shot-[0-9]+\\.jpg")) && f.length() > 0 }?.sortedBy { it.name } ?: emptyList()
        val best = try { (chosenBase ?: java.io.File(directory, java.io.File(directory, "best.txt").readText().trim())).canonicalFile } catch (_: Exception) { null }
        if (best == null || best.parentFile != directory.canonicalFile || best !in shots.map { it.canonicalFile } || shots.size < 2) { toast("Not enough stack photos to edit"); return }
        closePhotoViewer()
        val editor = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK); isClickable = true }
        val bar = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(4), dp(8), dp(4)) }
        val back = action("Back", "Back to source shots") { compareStackShots(uri, directory) }
        val heading = TextView(this).apply { text = "Loading stack…"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; textSize = 13f }
        bar.addView(back); bar.addView(heading, LinearLayout.LayoutParams(0, -2, 1f)); editor.addView(bar)
        val imageSlot = FrameLayout(this); editor.addView(imageSlot, LinearLayout.LayoutParams(-1, 0, 1f))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(10), dp(4), dp(10), dp(8)) }
        val sourceRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        val previousSource = action("◀", "Previous replacement shot") { }
        val sourceLabel = TextView(this).apply { setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER; text = "Replacement shot" }
        val nextSource = action("▶", "Next replacement shot") { }
        sourceRow.addView(previousSource, LinearLayout.LayoutParams(dp(52), dp(48)))
        sourceRow.addView(sourceLabel, LinearLayout.LayoutParams(0, -2, 1f))
        sourceRow.addView(nextSource, LinearLayout.LayoutParams(dp(52), dp(48)))
        val sizeLabel = TextView(this).apply { text = "Brush size"; setTextColor(Color.WHITE); textSize = 12f }
        val size = SeekBar(this).apply { max = 100; progress = 35; contentDescription = "Brush size" }
        val buttons = LinearLayout(this).apply { gravity = Gravity.CENTER }
        val reset = action("Reset", "Reset brush edits") { }
        val compare = action("Show source", "Show the replacement shot") { }
        val save = action("Save", "Save edited stack photo") { }
        buttons.addView(reset); buttons.addView(compare); buttons.addView(save)
        controls.addView(sourceRow); controls.addView(sizeLabel); controls.addView(size); controls.addView(buttons); editor.addView(controls)
        photoViewer = editor; cameraRoot.addView(editor, FrameLayout.LayoutParams(-1, -1))
        controls.visibility = View.INVISIBLE
        displayExecutor.execute {
            val base = try { DocScanner.decodeUpright(best, 4_000_000L) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            main.post {
                if (photoViewer !== editor) { base?.recycle(); return@post }
                if (base == null) { closePhotoViewer(); toast("Could not load stack photos"); return@post }
                val original = base.copy(Bitmap.Config.ARGB_8888, false)
                val brush = StackBrush(this, base); imageSlot.addView(brush, FrameLayout.LayoutParams(-1, -1))
                controls.visibility = View.VISIBLE
                heading.text = "Choose a source and paint on the photo"
                var generation = 0
                var sourceIndex = shots.indexOfFirst { it.canonicalFile != best }.coerceAtLeast(0)
                fun loadSource() {
                        val position = sourceIndex
                        val request = ++generation; brush.setDonor(null); brush.showingDonor = false; compare.text = "Show source"; compare.isEnabled = false
                        sourceLabel.text = "Source ${position + 1} / ${shots.size}"
                        previousSource.isEnabled = position > 0; nextSource.isEnabled = position < shots.lastIndex
                        heading.text = "Aligning source… Please wait"
                        displayExecutor.execute {
                            var donor: Bitmap? = null
                            val aligned = try { donor = DocScanner.decodeUpright(shots[position], 4_000_000L); donor?.let { StackBrush.align(original, it) } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null } finally { donor?.recycle() }
                            main.post { if (photoViewer === editor && generation == request) { brush.setDonor(aligned); compare.isEnabled = aligned != null; heading.text = if (aligned == null) "This shot does not line up · choose another" else "Paint on photo to copy from source" } else aligned?.recycle() }
                        }
                }
                previousSource.setOnClickListener { if (sourceIndex > 0) { sourceIndex--; loadSource() } }
                nextSource.setOnClickListener { if (sourceIndex < shots.lastIndex) { sourceIndex++; loadSource() } }
                compare.setOnClickListener { brush.showingDonor = !brush.showingDonor; compare.text = if (brush.showingDonor) "Paint" else "Show source"; heading.text = if (brush.showingDonor) "Source preview · tap Paint to brush" else "Paint on photo to copy from source" }
                loadSource()
                size.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {} ; override fun onStopTrackingTouch(s: SeekBar?) {}; override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { brush.brushSize = dp(16 + p).toFloat() } })
                reset.setOnClickListener { Canvas(base).drawBitmap(original, 0f, 0f, null); brush.invalidate() }
                save.setOnClickListener {
                    save.isEnabled = false; controls.isEnabled = false; heading.text = "Saving…"
                    val copy = try { base.copy(Bitmap.Config.ARGB_8888, false) } catch (_: OutOfMemoryError) { null }
                    if (copy == null) { save.isEnabled = true; heading.text = "Not enough memory to save"; return@setOnClickListener }
                    beautyExecutor.execute {
                        var saved: android.net.Uri? = null
                        var temp: java.io.File? = null
                        try {
                            val file = java.io.File.createTempFile("stack-edit-", ".jpg", cacheDir); temp = file
                            if (!file.outputStream().use { copy.compress(Bitmap.CompressFormat.JPEG, 95, it) }) throw java.io.IOException("Encoding failed")
                            UltraMerge.copyExif(best, file, "Smart Cam stack edit")
                            ExifInterface(file.absolutePath).apply { setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL.toString()); saveAttributes() }
                            saved = insertPhoto(file, "SmartCam_stack_edit_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + ".jpg")
                        } catch (_: Exception) { } finally { temp?.delete(); copy.recycle() }
                        main.post {
                            if (isDestroyed) return@post
                            if (saved == null) { save.isEnabled = true; heading.text = "Could not save; try again" }
                            else { finishPhoto(saved!!); closePhotoViewer(); openGallery(reviewUri = saved); finishStackChoice(uri, directory) }
                        }
                    }
                }
            }
        }
    }

    // ---------------- Panorama ----------------
    private fun panoHint() = when (panoFiles.size) { 0 -> "Panorama · shoot, turn right a little, shoot again (2–3 photos)"; 1 -> "Photo 1 of 3 · turn right until the ghost lines up, shoot"; else -> "Photo ${panoFiles.size} of 3 · one more, or tap ✓ to join" }
    private fun updatePanoUi() {
        panoBar.visibility = if (panoFiles.isNotEmpty() || panoBusy) View.VISIBLE else View.GONE
        panoDone.visibility = if (panoFiles.size >= 2 || panoBusy) View.VISIBLE else View.GONE
        panoDone.text = if (panoBusy) "Joining…" else "✓ Make panorama (${panoFiles.size})"; panoDone.isEnabled = !panoBusy
        if (!recordingActive && selectedMode == "Panorama" && !panoBusy) status.text = panoHint()
    }
    @androidx.annotation.OptIn(androidx.camera.camera2.interop.ExperimentalCamera2Interop::class)
    private fun lockExposure(lock: Boolean) {
        val c = camera ?: return
        try {
            val control = androidx.camera.camera2.interop.Camera2CameraControl.from(c.cameraControl)
            if (lock) control.setCaptureRequestOptions(androidx.camera.camera2.interop.CaptureRequestOptions.Builder().setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AE_LOCK, true).setCaptureRequestOption(android.hardware.camera2.CaptureRequest.CONTROL_AWB_LOCK, true).build())
            else control.clearCaptureRequestOptions()
        } catch (_: Exception) { }
    }
    private fun removeGhost() { panoGhost?.let { cameraRoot.removeView(it) }; panoGhost = null }
    /** The right third of the last shot, faint on the left of the screen: turn until it lines up. */
    private fun showGhost(frame: Bitmap?) {
        removeGhost(); if (frame == null) return
        val third = Bitmap.createBitmap(frame, frame.width * 2 / 3, 0, frame.width / 3, frame.height); if (third !== frame) frame.recycle()
        val ghost = ImageView(this).apply { setImageBitmap(third); scaleType = ImageView.ScaleType.FIT_XY; alpha = .45f; isClickable = false }
        panoGhost = ghost
        cameraRoot.addView(ghost, 1, FrameLayout.LayoutParams(preview.width / 3, preview.height).apply { leftMargin = preview.left - cameraRoot.paddingLeft; topMargin = preview.top - cameraRoot.paddingTop })
    }
    private fun resetPanorama() { panoFiles.forEach { it.delete() }; panoFiles.clear(); removeGhost(); lockExposure(false); panoBusy = false; updatePanoUi() }
    private fun takePanoramaShot(shot: ImageCapture) {
        if (panoBusy || panoFiles.size >= 3) return
        val file = java.io.File(cacheDir, "pano-${System.currentTimeMillis()}.jpg")
        vibrateShutter(); photosInFlight++
        shot.takePicture(ImageCapture.OutputFileOptions.Builder(file).build(), ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                photosInFlight = maxOf(0, photosInFlight - 1)
                if (selectedMode != "Panorama") { file.delete(); return }
                panoFiles.add(file); if (panoFiles.size == 1) lockExposure(true)
                updatePanoUi(); if (panoFiles.size >= 3) makePanorama()
            }
            override fun onError(e: ImageCaptureException) { photosInFlight = maxOf(0, photosInFlight - 1); file.delete(); toast("Capture failed: ${e.message}") }
        })
        // The ghost (only while held upright; sideways the screen edges don't match the turn).
        showGhost(if (deviceRotation == Surface.ROTATION_0 && panoFiles.size < 2) try { preview.bitmap } catch (_: Exception) { null } else null)
        shutterFeedback()
    }
    private fun makePanorama() {
        if (panoBusy || panoFiles.size < 2) return
        panoBusy = true; removeGhost(); updatePanoUi(); status.text = "Joining ${panoFiles.size} photos into a panorama…"
        val files = panoFiles.toList()
        val zoom = camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f
        val info = camera?.let { try { Camera2CameraInfo.from(it.cameraInfo) } catch (_: Exception) { null } }
        val focalMm = info?.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull() ?: 0f
        val sensor = info?.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)
        beautyExecutor.execute {
            var uri: android.net.Uri? = null; var message: String
            try {
                val photos = files.mapNotNull { DocScanner.decodeUpright(it, 3_000_000L) }
                if (photos.size < 2) throw IllegalStateException("Photos could not be read")
                val w = photos[0].width; val h = photos[0].height
                val same = photos.map { if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true).also { _ -> it.recycle() } }
                val f = Panorama.focalPx(focalMm, sensor?.width ?: 0f, sensor?.height ?: 0f, w, h, zoom)
                val result = Panorama.stitch(same, f); same.forEach { it.recycle() }
                message = result.message
                result.bitmap?.let { pano ->
                    val name = "SmartCam_pano_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis()) + ".jpg"
                    val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, name); put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Smart Cam"); put(MediaStore.Images.Media.IS_PENDING, 1) }
                    val target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    if (target != null) {
                        contentResolver.openOutputStream(target, "w")!!.use { pano.compress(Bitmap.CompressFormat.JPEG, 94, it) }
                        contentResolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null); uri = target
                    }
                    pano.recycle()
                }
            } catch (_: OutOfMemoryError) { message = "Not enough memory to join the photos" } catch (e: Exception) { message = "Panorama failed: ${e.message}" }
            main.post {
                if (isDestroyed) return@post
                resetPanorama()
                val saved = uri
                if (saved == null) toast(message)
                else { lastPhoto = saved; getPreferences(MODE_PRIVATE).edit().putString("lastPhoto", saved.toString()).putString("lastMedia", saved.toString()).putBoolean("lastMediaVideo", false).apply(); refreshGalleryThumb(saved); openGallery(reviewUri = saved) }
            }
        }
    }

    // ---------------- Document mode ----------------
    private fun updateDocumentUi() {
        val doc = selectedMode == "Document"
        docOverlay.visibility = if (doc) View.VISIBLE else View.GONE; if (!doc) docOverlay.clear()
        val count = DocScanner.sessionPages(this).size
        docButton.visibility = if (count > 0 || docProcessing > 0) View.VISIBLE else View.GONE
        docButton.text = (if (count == 1) "1 page" else "$count pages") + (if (docProcessing > 0) " · scanning…" else "  ·  Finish")
    }
    /** Finds the page in an analysis frame and draws it on the preview. */
    private fun detectDocument(image: ImageProxy) {
        val plane = image.planes[0]; val buffer = plane.buffer; val rowStride = plane.rowStride; val pixelStride = plane.pixelStride
        val crop = image.cropRect
        val step = maxOf(1, maxOf(crop.width(), crop.height()) / 200); val w = crop.width() / step; val h = crop.height() / step
        val gray = IntArray(w * h)
        for (y in 0 until h) { val row = (crop.top + y * step) * rowStride; for (x in 0 until w) gray[y * w + x] = buffer.get(row + (crop.left + x * step) * pixelStride).toInt() and 0xFF }
        val quad = DocScanner.detect(gray, w, h)
        val rotation = image.imageInfo.rotationDegrees; val mirror = facing == CameraSelector.LENS_FACING_FRONT
        main.post {
            if (isDestroyed || selectedMode != "Document") return@post
            if (quad == null) { docOverlay.update(null, ""); return@post }
            val vw = docOverlay.width.toFloat(); val vh = docOverlay.height.toFloat(); val pts = FloatArray(8)
            for (i in 0..3) {
                val u = quad.pts[i * 2]; val v = quad.pts[i * 2 + 1]
                var x = when (rotation) { 90 -> 1 - v; 180 -> 1 - u; 270 -> v; else -> u }; val y = when (rotation) { 90 -> u; 180 -> 1 - v; 270 -> 1 - u; else -> v }
                if (mirror) x = 1 - x
                pts[i * 2] = x * vw; pts[i * 2 + 1] = y * vh
            }
            val ordered = DocScanner.order(pts)
            docOverlay.update(ordered, quad.size.label)
            if (vw > 0 && vh > 0) { liveQuad = FloatArray(8) { if (it % 2 == 0) ordered[it] / vw else ordered[it] / vh }; liveQuadAt = SystemClock.elapsedRealtime() }
            if (!recordingActive && !isCapturing && SystemClock.elapsedRealtime() > statusHold) status.text = (if (quad.size == PaperSize.PAGE) "Page" else "${quad.size.label} page") + " found · hold still and shoot"
        }
    }
    /** Shoots a page: camera focuses, then the page is cut out, straightened, evened and sharpened in the background. */
    private fun takeDocumentPage(shot: ImageCapture) {
        isCapturing = true; setShutterAlpha(.5f)
        val live = liveQuadForPhoto()
        val raw = java.io.File(cacheDir, "doc-raw-${System.currentTimeMillis()}.jpg")
        vibrateShutter()
        shot.takePicture(ImageCapture.OutputFileOptions.Builder(raw).build(), ContextCompat.getMainExecutor(this), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(result: ImageCapture.OutputFileResults) {
                isCapturing = false; setShutterAlpha(1f); docProcessing++; updateDocumentUi(); status.text = "Scanning page…"
                beautyExecutor.execute {
                    val page = try {
                        DocScanner.decodeUpright(raw)?.let { photo ->
                            val scan = DocScanner.scanPage(photo, live)
                            val file = DocScanner.savePage(this@MainActivity, System.currentTimeMillis().toString(), photo, scan)
                            photo.recycle(); scan.page.recycle()
                            // Same page shot twice by accident? Keep the sharper shot, skip the other.
                            var dup: Pair<String, String>? = null
                            val sig = DocScanner.pageSignature(file)
                            if (sig != null) for (other in DocScanner.sessionPages(this@MainActivity).filter { it != file }.reversed()) {
                                if (DocScanner.dupOf(this@MainActivity, other) != null) continue
                                val otherSig = DocScanner.pageSignature(other) ?: continue
                                if (DocScanner.isSamePage(sig, otherSig)) {
                                    val newKey = DocScanner.keyOf(file); val oldKey = DocScanner.keyOf(other)
                                    dup = if (DocScanner.sharpness(file) > DocScanner.sharpness(other) * 1.15) oldKey to newKey else newKey to oldKey
                                    DocScanner.markDuplicate(this@MainActivity, dup.first, dup.second); break
                                }
                            }
                            Triple(file, scan, dup)
                        }
                    } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                    raw.delete()
                    main.post {
                        if (isDestroyed) return@post
                        docProcessing--; updateDocumentUi()
                        if (page == null) toast("Could not scan the page")
                        else {
                            val count = DocScanner.sessionPages(this@MainActivity).size
                            val dup = page.third
                            if (dup != null) {
                                docSkipped.add(dup.first)
                                val keys = DocScanner.sessionPages(this@MainActivity).map { DocScanner.keyOf(it) }
                                val newNo = keys.indexOf(DocScanner.keyOf(page.first)) + 1; val otherNo = keys.indexOf(if (dup.first == DocScanner.keyOf(page.first)) dup.second else dup.first) + 1
                                statusHold = SystemClock.elapsedRealtime() + 4500; status.text = "Page $newNo is the same as page $otherNo · the " + (if (dup.first == DocScanner.keyOf(page.first)) "new" else "earlier, blurrier") + " shot is skipped (tap it in the review to keep it)"
                            } else
                            statusHold = SystemClock.elapsedRealtime() + 4500; status.text = "Page $count saved · ${page.second.size.label}" + when { !page.second.found -> " · no edges found, whole photo kept (✂ in review to set corners)"; page.second.fromLive -> " · cut by the outline you saw"; else -> "" }
                        }
                    }
                }
                drainPendingCapture()
            }
            override fun onError(e: ImageCaptureException) { isCapturing = false; setShutterAlpha(1f); raw.delete(); toast("Capture failed: ${e.message}"); drainPendingCapture() }
        })
        shutterFeedback()
    }
    /** The live outline seen within the last second, turned to the upright photo (screen stays portrait, the phone may not). */
    private fun liveQuadForPhoto(): FloatArray? {
        val q = liveQuad ?: return null
        if (SystemClock.elapsedRealtime() - liveQuadAt > 1000) return null
        val out = FloatArray(8)
        for (i in 0..3) {
            val vx = q[i * 2]; val vy = q[i * 2 + 1]
            val (px, py) = when (deviceDegrees) { 90 -> (1 - vy) to vx; 180 -> (1 - vx) to (1 - vy); 270 -> vy to (1 - vx); else -> vx to vy }
            out[i * 2] = px; out[i * 2 + 1] = py
        }
        return DocScanner.order(out)
    }
    private fun closePageEditor() { pageEditor?.let { cameraRoot.removeView(it) }; pageEditor = null }
    /** Corner editor for one page: drag corners or edges onto the page, with a magnifier. */
    private fun openPageEditor(page: java.io.File) {
        if (pageEditor != null) return
        val source = DocScanner.sourceOf(this, page)
        if (!source.exists()) { toast("This page was shot before corner editing; shoot it again to adjust corners"); return }
        val screen = FrameLayout(this).apply { setBackgroundColor(0xFF0E1014.toInt()); isClickable = true; isFocusable = true }
        pageEditor = screen; cameraRoot.addView(screen, FrameLayout.LayoutParams(-1, -1))
        val title = TextView(this).apply { text = "Drag a corner or an edge onto the page"; setTextColor(Color.WHITE); textSize = 15f; gravity = Gravity.CENTER_VERTICAL }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)) }
        top.addView(iconAction(R.drawable.ic_back, "Cancel") { closePageEditor() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        screen.addView(top, FrameLayout.LayoutParams(-1, dp(72), Gravity.TOP))
        displayExecutor.execute {
            val photo = try { DocScanner.decodeUpright(source, 4_000_000L) } catch (_: Throwable) { null }
            main.post {
                if (pageEditor !== screen) { photo?.recycle(); return@post }
                if (photo == null) { toast("Could not open the photo"); closePageEditor(); return@post }
                val editor = CornerCropView(this, photo, DocScanner.quadOf(this, page))
                screen.addView(editor, 0, FrameLayout.LayoutParams(-1, -1).apply { topMargin = dp(72); bottomMargin = dp(96) })
                val bar = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(12), dp(12), dp(12), dp(20)) }
                bar.addView(iconAction(R.drawable.ic_reset, "Find the page again") {
                    val (g, gw, gh) = DocScanner.grayOf(photo, 320)
                    val found = DocScanner.detect(g, gw, gh)
                    if (found != null) { editor.setQuad(found.pts); title.text = "${found.size.label} page found · adjust if needed" } else toast("No page edges found; drag the corners")
                }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(dp(10), 0, dp(10), 0) })
                bar.addView(action("Whole photo", "Use the whole photo") { editor.setQuad(DocScanner.FULL_FRAME) }, LinearLayout.LayoutParams(-2, dp(48)).apply { setMargins(dp(10), 0, dp(10), 0) })
                val apply = iconAction(R.drawable.ic_save, "Apply corners") { }.apply { background = pill(0xFFFFD600.toInt(), 28f); setColorFilter(0xFF1B1B1B.toInt()) }
                apply.setOnClickListener {
                    apply.isEnabled = false; title.text = "Cutting the page…"
                    val quad = editor.quad()
                    beautyExecutor.execute {
                        val out = try { DocScanner.recrop(this, page, quad) } catch (_: Throwable) { null }
                        main.post {
                            if (isDestroyed) return@post
                            if (out == null) { apply.isEnabled = true; title.text = "Could not cut the page"; return@post }
                            closePageEditor(); closeDocumentReview(); openDocumentReview()
                        }
                    }
                }
                bar.addView(apply, LinearLayout.LayoutParams(dp(60), dp(60)).apply { setMargins(dp(10), 0, dp(10), 0) })
                screen.addView(bar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))
            }
        }
    }
    private fun closeDocumentReview() { docReview?.let { cameraRoot.removeView(it) }; docReview = null; updateDocumentUi() }
    /** All pages just shot, one under another: tap to skip pages, choose PDF / long picture / pages, then B/W or color. */
    private fun openDocumentReview() {
        if (docReview != null) return
        dismissCapturePreview()
        val pages = DocScanner.sessionPages(this)
        if (pages.isEmpty()) { toast(if (docProcessing > 0) "Still scanning the page…" else "No document pages yet"); return }
        val skipped = pages.filter { DocScanner.keyOf(it) in docSkipped }.toMutableSet()
        var output = DocScanner.Output.PDF
        val screen = FrameLayout(this).apply { setBackgroundColor(0xFF15171C.toInt()); isClickable = true; isFocusable = true }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(76), dp(16), dp(250)) }
        screen.addView(ScrollView(this).apply { addView(list) }, FrameLayout.LayoutParams(-1, -1))
        val title = TextView(this).apply { setTextColor(Color.WHITE); textSize = 17f; typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL); gravity = Gravity.CENTER_VERTICAL }
        val save = iconAction(R.drawable.ic_save, "Save document") { }.apply { background = pill(0xFFFFD600.toInt(), 26f); setColorFilter(0xFF1B1B1B.toInt()) }
        fun refresh() { val n = pages.size - skipped.size; title.text = "Document · $n of ${pages.size} page${if (pages.size == 1) "" else "s"}"; save.isEnabled = n > 0; save.alpha = if (n > 0) 1f else .4f }
        pages.forEachIndexed { i, page ->
            val frame = FrameLayout(this)
            val image = ImageView(this).apply { adjustViewBounds = true; scaleType = ImageView.ScaleType.FIT_CENTER; setBackgroundColor(Color.WHITE); contentDescription = "Page ${i + 1}, tap to skip" }
            frame.addView(image, FrameLayout.LayoutParams(-1, -2))
            val badge = TextView(this).apply { text = "${i + 1} · ${DocScanner.sizeOf(page).label}"; setTextColor(0xFF1B1B1B.toInt()); textSize = 13f; setPadding(dp(10), dp(4), dp(10), dp(4)); background = pill(0xE6FFD600.toInt(), 14f) }
            frame.addView(badge, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.LEFT).apply { setMargins(dp(8), dp(8), 0, 0) })
            val sameAs = DocScanner.dupOf(this, page)?.let { k -> pages.indexOfFirst { DocScanner.keyOf(it) == k } + 1 }?.takeIf { it > 0 }
            val mark = TextView(this).apply { text = if (sameAs != null) "Same as page $sameAs · skipped · tap to include" else "Skipped · tap to include"; setTextColor(Color.WHITE); textSize = 18f; gravity = Gravity.CENTER; setPadding(dp(16), dp(10), dp(16), dp(10)); background = pill(0xDD000000.toInt(), 22f); visibility = View.GONE }
            frame.addView(mark, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
            fun paintSkip() { val off = page in skipped; image.alpha = if (off) .25f else 1f; mark.visibility = if (off) View.VISIBLE else View.GONE }
            frame.setOnClickListener { if (!skipped.remove(page)) skipped.add(page); if (page in skipped) docSkipped.add(DocScanner.keyOf(page)) else docSkipped.remove(DocScanner.keyOf(page)); paintSkip(); refresh() }
            paintSkip()
            frame.addView(iconAction(R.drawable.ic_crop, "Adjust page corners") { openPageEditor(page) }.apply { background = pill(0xE6FFD600.toInt(), 24f); setColorFilter(0xFF1B1B1B.toInt()) }, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.RIGHT).apply { setMargins(0, dp(8), dp(8), 0) })
            list.addView(frame, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(14) })
            displayExecutor.execute {
                val o = BitmapFactory.Options().apply { inSampleSize = 2 }
                val b = try { BitmapFactory.decodeFile(page.absolutePath, o) } catch (_: Throwable) { null }
                main.post { if (docReview === screen && b != null) image.setImageBitmap(b) }
            }
        }
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(12), dp(12), dp(12), dp(12)); background = scrim(true) }
        top.addView(iconAction(R.drawable.ic_back, "Keep shooting pages") { closeDocumentReview() }, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(12) })
        top.addView(title, LinearLayout.LayoutParams(0, -2, 1f))
        screen.addView(top, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(12), dp(12), dp(12), dp(16)); background = pill(0xF0080D14.toInt(), 24f) }
        panel.addView(TextView(this).apply { text = "Tap a page to skip it · Save as"; setTextColor(0xFFD4D8E8.toInt()); textSize = 13f; gravity = Gravity.CENTER })
        val outputs = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(0, dp(8), 0, dp(10)) }
        val choices = listOf(DocScanner.Output.PDF to "PDF", DocScanner.Output.LONG_IMAGE to "Long picture", DocScanner.Output.PAGES to "Pages")
        val chips = choices.map { (value, name) -> action(name, "Save as $name") { }.also { it.tag = value } }
        fun paint() { for (c in chips) { val on = c.tag == output; c.background = pill(if (on) 0xFFD3E3FF.toInt() else 0xCC30343F.toInt(), 22f); c.setTextColor(if (on) 0xFF182338.toInt() else 0xFFF1F1F7.toInt()) } }
        for (c in chips) { c.setOnClickListener { output = c.tag as DocScanner.Output; paint() }; outputs.addView(c, LinearLayout.LayoutParams(-2, dp(44)).apply { setMargins(dp(4), 0, dp(4), 0) }) }
        paint(); panel.addView(outputs)
        val actions = LinearLayout(this).apply { gravity = Gravity.CENTER }
        actions.addView(save, LinearLayout.LayoutParams(dp(60), dp(60)).apply { setMargins(dp(12), 0, dp(12), 0) })
        actions.addView(iconAction(R.drawable.ic_delete, "Discard all pages") {
            android.app.AlertDialog.Builder(this).setTitle("Discard ${pages.size} page${if (pages.size == 1) "" else "s"}?").setNegativeButton("Cancel", null).setPositiveButton("Discard") { _, _ -> docSkipped.clear(); DocScanner.clearSession(this); closeDocumentReview(); status.text = "Pages discarded" }.show()
        }, LinearLayout.LayoutParams(dp(52), dp(52)).apply { setMargins(dp(12), 0, dp(12), 0) })
        panel.addView(actions)
        screen.addView(panel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { setMargins(dp(12), 0, dp(12), dp(12)) })
        save.setOnClickListener {
            val chosen = pages.filter { it !in skipped }; if (chosen.isEmpty()) return@setOnClickListener
            // Ask the name (suggested from the first words on the first page) and B/W or colour.
            val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
            val fallback = "document-$date"
            val nameField = EditText(this).apply { setText(fallback); setSingleLine(); selectAll(); hint = fallback }
            var typed = false; var settingName = false
            nameField.addTextChangedListener(object : android.text.TextWatcher { override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}; override fun afterTextChanged(e: android.text.Editable?) { if (!settingName) typed = true } })
            val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(20), dp(8), dp(20), 0) }
            val reading = TextView(this).apply { text = "Reading the first words…"; textSize = 12f }
            box.addView(nameField); box.addView(reading)
            fun startSave(bw: Boolean) {
                val out = output; val wanted = DocScanner.cleanName(nameField.text.toString(), fallback)
                save.isEnabled = false; title.text = "Saving ${chosen.size} page${if (chosen.size == 1) "" else "s"}…"
                beautyExecutor.execute {
                    val result = try { DocScanner.export(this, chosen, out, bw, wanted) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                    val saved = result?.uris ?: emptyList()
                    main.post {
                        if (isDestroyed) return@post
                        if (saved.isEmpty()) { save.isEnabled = true; refresh(); toast("Could not save the document"); return@post }
                        docSkipped.clear(); DocScanner.clearSession(this); closeDocumentReview()
                        val base = result!!.base
                        val where = if (out == DocScanner.Output.PDF) "Documents/Smart Cam" else "Pictures/Smart Cam/Documents"
                        val what = when (out) { DocScanner.Output.PDF -> "$base.pdf"; DocScanner.Output.LONG_IMAGE -> "$base.jpg"; else -> "$base-1…${saved.size}.jpg" }
                        val mime = if (out == DocScanner.Output.PDF) "application/pdf" else "image/jpeg"
                        android.app.AlertDialog.Builder(this).setTitle("Document saved").setMessage("$what\n${chosen.size} page${if (chosen.size == 1) "" else "s"} · ${if (bw) "B/W" else "Color"}\nin $where")
                            .setPositiveButton("Done", null)
                            .setNeutralButton("Share") { _, _ -> try { startActivity(Intent.createChooser(if (saved.size == 1) Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, saved[0]) else Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(saved)), "Share document").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Exception) { toast("No app to share with") } }
                            .setNegativeButton("Open") { _, _ -> try { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(saved[0], mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) } catch (_: Exception) { toast("No app to open it") } }.show()
                        status.text = "Document saved"
                    }
                }
            }
            val dialog = android.app.AlertDialog.Builder(this).setTitle("Save as").setView(box)
                .setPositiveButton("Color") { _, _ -> startSave(false) }
                .setNeutralButton("Black & white") { _, _ -> startSave(true) }
                .setNegativeButton("Cancel", null).show()
            // Suggest a name from the text on the first page (on-device text recognition).
            try {
                textRecognizer.process(InputImage.fromFilePath(this, android.net.Uri.fromFile(chosen[0]))).addOnSuccessListener { text ->
                    if (!dialog.isShowing) return@addOnSuccessListener
                    val blocks = text.textBlocks.sortedBy { it.boundingBox?.top ?: 0 }.joinToString(" ") { it.text }
                    val suggestion = DocScanner.suggestName(date, blocks)
                    if (!typed) { settingName = true; nameField.setText(suggestion); nameField.selectAll(); settingName = false }
                    reading.text = if (suggestion == fallback) "No words found on the first page" else "Named from the first words · edit if you like"
                }.addOnFailureListener { if (dialog.isShowing) reading.text = "Could not read the page" }
            } catch (_: Exception) { reading.text = "Could not read the page" }
        }
        refresh()
        docReview = screen; cameraRoot.addView(screen, FrameLayout.LayoutParams(-1, -1))
    }
    private fun hasLocationPermission() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    private fun startLocationUpdates() { if (!hasLocationPermission()) return; try { val manager = getSystemService(LOCATION_SERVICE) as LocationManager; for (provider in listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) if (manager.isProviderEnabled(provider)) manager.requestLocationUpdates(provider, 10000L, 10f, locationListener) } catch (_: SecurityException) { } catch (_: IllegalArgumentException) { } }
    private fun lookLocation(): Location? { if (!hasLocationPermission()) return null; return try { val manager = getSystemService(LOCATION_SERVICE) as LocationManager; listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER).mapNotNull { try { manager.getLastKnownLocation(it) } catch (_: Exception) { null } }.filter { System.currentTimeMillis() - it.time in 0..120000L && it.hasAccuracy() && it.accuracy <= 250f }.minByOrNull { it.accuracy } } catch (_: Exception) { null } }
    private fun currentLocation(): Location? = if (locationEnabled) lookLocation() else null
    private fun updateLookLocation(location: Location) {
        if (!location.hasAccuracy() || location.accuracy > 250f || System.currentTimeMillis() - location.time !in 0..120000L) return
        val prefs = getPreferences(MODE_PRIVATE)
        if (!prefs.getBoolean("lookResetByLocation", true) || !prefs.contains("temporaryLook")) return
        if (!prefs.contains("lookAnchorLat")) {
            prefs.edit().putLong("lookAnchorLat", java.lang.Double.doubleToRawLongBits(location.latitude)).putLong("lookAnchorLon", java.lang.Double.doubleToRawLongBits(location.longitude)).putFloat("lookAnchorAccuracy", location.accuracy).apply(); return
        }
        val anchor = Location("preset").apply { latitude = java.lang.Double.longBitsToDouble(prefs.getLong("lookAnchorLat", 0)); longitude = java.lang.Double.longBitsToDouble(prefs.getLong("lookAnchorLon", 0)) }
        if (anchor.distanceTo(location) > maxOf(500f, 2f * (location.accuracy + prefs.getFloat("lookAnchorAccuracy", 0f)))) {
            prefs.edit().remove("temporaryLook").remove("lookDay").remove("lookAnchorLat").remove("lookAnchorLon").remove("lookAnchorAccuracy").apply()
            if (!isFinishing && !isDestroyed) { resetLookInViewer?.invoke(); toast("Temporary color reset after moving; saved default kept") }
        }
    }
    private fun applyPreset() { val c = camera ?: return; val state = c.cameraInfo.exposureState; if (state.isExposureCompensationSupported) { val range = state.exposureCompensationRange; val desired = when (photoType) { "Document" -> 1; "Nature" -> -1; else -> 0 }.coerceIn(range.lower, range.upper); c.cameraControl.setExposureCompensationIndex(desired); exposure.progress = if (range.upper == range.lower) 50 else (desired - range.lower) * 100 / (range.upper - range.lower) } }
    private fun showSettings() {
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(24),dp(8),dp(24),dp(8)) }
        content.addView(Switch(this).apply { text = "Reset temporary color when I move"; isChecked = getPreferences(MODE_PRIVATE).getBoolean("lookResetByLocation", true); setOnCheckedChangeListener { _, checked -> getPreferences(MODE_PRIVATE).edit().putBoolean("lookResetByLocation", checked).remove("lookAnchorLat").remove("lookAnchorLon").apply(); if (checked) { if (hasLocationPermission()) { startLocationUpdates(); lookLocation()?.let { updateLookLocation(it) } } else lookLocationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) } } })
        content.addView(TextView(this).apply { text = "A move of about 500 m or more resets temporary looks when location is available. Saved defaults remain."; textSize = 12f })
        content.addView(TextView(this).apply { text = "Default color look"; textSize = 18f; setTypeface(null, Typeface.BOLD); setPadding(0, dp(8), 0, dp(4)) })
        val defaultButton = Button(this)
        fun refreshDefaultLabel() { val value = readLook("defaultLook") ?: PhotoLook(); val saved = savedLooks(); val match = saved.keys().asSequence().firstOrNull { PhotoLook.fromJson(saved.optJSONObject(it)) == value }; defaultButton.text = "Default: ${match ?: value.base + if (value != PhotoLook(base = value.base)) " + Custom" else ""}" }
        refreshDefaultLabel()
        defaultButton.setOnClickListener {
            val saved = savedLooks(); val names = saved.keys().asSequence().toList().sorted()
            val options = arrayOf("Natural", "iPhone", "Pixel") + names.map { "Preset: $it" }
            android.app.AlertDialog.Builder(this).setTitle("Default photo look").setItems(options) { _, position ->
                val look = if (position < 3) PhotoLook(base = options[position]) else PhotoLook.fromJson(saved.optJSONObject(names[position - 3]))
                setDefaultLook(look); refreshDefaultLabel(); toast("Default photo look set")
            }.setNegativeButton("Cancel", null).show()
        }
        content.addView(defaultButton)
        content.addView(TextView(this).apply { text = "Built-in looks use their own colors. Choose a saved preset to use your custom adjustments."; textSize = 12f })
        content.addView(Switch(this).apply { text = "Vibrate when taking a photo"; isChecked = shutterVibrate; setPadding(0,dp(12),0,0); setOnCheckedChangeListener { _, checked -> shutterVibrate = checked; getPreferences(MODE_PRIVATE).edit().putBoolean("shutterVibrate", checked).apply() } })
        val animalLabel = TextView(this).apply { text = "Animal beautify: $animalStrength%"; setPadding(0,dp(12),0,0) }
        val animals = SeekBar(this).apply { max = 100; progress = animalStrength; isEnabled = aiEnabled; contentDescription = "Animal beautify strength" }
        animals.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {} ; override fun onStopTrackingTouch(s: SeekBar?) {} ; override fun onProgressChanged(s: SeekBar?, value: Int, user: Boolean) { if (user) { animalStrength = value; animalLabel.text = "Animal beautify: $value%"; getPreferences(MODE_PRIVATE).edit().putInt("animalStrength", value).apply() } } })
        val aiSwitch = Switch(this).apply { text = "Use AI"; isChecked = aiEnabled }
        val beautyLabel = TextView(this).apply { text = "Beautify: $beautyStrength%"; setPadding(0,dp(12),0,0) }
        val beauty = SeekBar(this).apply { max = 100; progress = beautyStrength; isEnabled = aiEnabled; contentDescription = "Beautify strength" }
        aiSwitch.setOnCheckedChangeListener { _, checked -> aiEnabled = checked; getPreferences(MODE_PRIVATE).edit().putBoolean("aiEnabled", checked).apply(); beauty.isEnabled = checked; animals.isEnabled = checked; if (!checked && selectedMode == "Auto") { photoType = "Auto"; suggestedMode = "Auto"; applyPreset(); updateModeLabel() } }
        beauty.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {} ; override fun onStopTrackingTouch(s: SeekBar?) {} ; override fun onProgressChanged(s: SeekBar?, value: Int, user: Boolean) { if (user) { beautyStrength = value; beautyLabel.text = "Beautify: $value%"; getPreferences(MODE_PRIVATE).edit().putInt("beautyStrength", value).apply() } } })
        content.addView(aiSwitch); content.addView(beautyLabel); content.addView(beauty)
        content.addView(TextView(this).apply { text = "Softens skin and adjusts eyes, nose and lips on detected faces. Processing stays on your device."; textSize = 12f })
        content.addView(animalLabel); content.addView(animals)
        content.addView(TextView(this).apply { text = "For pets and other animals: clearer fur, richer color and brighter eyes. Nothing is reshaped, and people in the photo are not changed. Set to 0% to turn off."; textSize = 12f })
        content.addView(Switch(this).apply { text = "Brighten backlit faces"; isChecked = autoFaceLight; setOnCheckedChangeListener { _, checked -> autoFaceLight = checked; getPreferences(MODE_PRIVATE).edit().putBoolean("autoFaceLight", checked).apply() } })
        content.addView(TextView(this).apply { text = "Gently brightens detected dark faces after capture while leaving the background unchanged. RAW originals are not modified."; textSize = 12f })
        val formatHeading = TextView(this).apply { text = "Photo format"; textSize = 18f; setTypeface(null,Typeface.BOLD); setPadding(0,dp(16),0,dp(4)) }; content.addView(formatHeading)
        val formats = arrayOf("JPEG", "HEIC")
        val formatSpinner = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, formats); setSelection(formats.indexOf(photoFormat).coerceAtLeast(0)) }
        formatSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener { override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {} ; override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { photoFormat = formats[position]; getPreferences(MODE_PRIVATE).edit().putString("photoFormat",photoFormat).apply() } }; content.addView(formatSpinner)
        content.addView(Switch(this).apply { text = "Keep RAW (DNG) original — slower shutter"; isChecked = saveRaw; setOnCheckedChangeListener { _, checked -> saveRaw = checked; getPreferences(MODE_PRIVATE).edit().putBoolean("saveRaw", checked).apply() } })
        content.addView(TextView(this).apply { text = "RAW requires a supported camera. The selected format and active color look are saved automatically; HEIC can take longer."; textSize = 12f })
        val videoHeading = TextView(this).apply { text = "Video"; textSize = 18f; setTypeface(null,Typeface.BOLD); setPadding(0,dp(16),0,dp(4)) }; content.addView(videoHeading)
        val soundSwitch = Switch(this).apply { text = "Record sound"; isChecked = videoAudio; setOnCheckedChangeListener { _, checked -> videoAudio = checked; getPreferences(MODE_PRIVATE).edit().putBoolean("videoAudio",checked).apply() } }; content.addView(soundSwitch)
        content.addView(TextView(this).apply { text = "Video quality"; setPadding(0,dp(8),0,0) })
        val qualities = arrayOf("SD", "HD", "FHD", "UHD")
        val qualitySpinner = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, qualities); setSelection(qualities.indexOf(videoQuality).coerceAtLeast(0)) }
        qualitySpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener { override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {} ; override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { videoQuality = qualities[position]; getPreferences(MODE_PRIVATE).edit().putString("videoQuality", videoQuality).apply() } }; content.addView(qualitySpinner)
        content.addView(TextView(this).apply { text = "The nearest supported quality is used if needed."; textSize = 12f })
        val qualityAtOpen = videoQuality
        val formatAtOpen = photoFormat
        val rawAtOpen = saveRaw
        val locationSwitch = Switch(this).apply { text = "Save location in photos"; isChecked = locationEnabled && hasLocationPermission(); setOnCheckedChangeListener { _, checked -> if (checked && !hasLocationPermission()) { isChecked = false; locationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) } else { locationEnabled = checked; getPreferences(MODE_PRIVATE).edit().putBoolean("location", checked).apply(); if (checked) startLocationUpdates() else (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(locationListener) } } }
        content.addView(locationSwitch); content.addView(TextView(this).apply { text = "Location is included when a recent device location is available."; textSize = 12f; setPadding(0,dp(4),0,dp(8)) }); content.addView(Button(this).apply { text = "Last photo details"; setOnClickListener { showPhotoDetails() } }); content.addView(Button(this).apply { text = "Camera diagnostics"; setOnClickListener { showDiagnostics() } })
        android.app.AlertDialog.Builder(this).setTitle("Settings").setView(ScrollView(this).apply { addView(content) }).setPositiveButton("Done", null).setOnDismissListener { if ((videoQuality != qualityAtOpen || photoFormat != formatAtOpen || saveRaw != rawAtOpen) && !recordingActive) bindCamera() }.show()
    }
    private fun showPhotoDetails() { val uri = lastPhoto ?: run { toast("Take a photo to see its details"); return }; try { contentResolver.openInputStream(uri)?.use { stream -> val exif = ExifInterface(stream); val lines = mutableListOf<String>(); fun add(label: String, value: String?) { if (!value.isNullOrBlank()) lines.add("$label\n$value") }; add("Captured", exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) ?: exif.getAttribute(ExifInterface.TAG_DATETIME)); add("Camera", listOfNotNull(exif.getAttribute(ExifInterface.TAG_MAKE), exif.getAttribute(ExifInterface.TAG_MODEL)).joinToString(" ")); add("Resolution", listOfNotNull(exif.getAttribute(ExifInterface.TAG_IMAGE_WIDTH), exif.getAttribute(ExifInterface.TAG_IMAGE_LENGTH)).joinToString(" × ")); add("Exposure", exif.getAttribute(ExifInterface.TAG_EXPOSURE_TIME)?.let { "$it sec" }); add("Aperture", exif.getAttribute(ExifInterface.TAG_F_NUMBER)?.let { "f/$it" }); add("ISO", exif.getAttribute(ExifInterface.TAG_ISO_SPEED_RATINGS)); add("Focal length", exif.getAttribute(ExifInterface.TAG_FOCAL_LENGTH)?.let { "$it mm" }); FloatArray(2).let { if (exif.getLatLong(it)) add("Location", "%.6f, %.6f".format(Locale.US, it[0], it[1])) }; android.app.AlertDialog.Builder(this).setTitle("Photo details").setMessage(if (lines.isEmpty()) "No photo details available." else lines.joinToString("\n\n")).setPositiveButton("Done", null).show() } } catch (e: Exception) { toast("Could not read photo details") } }
    private fun reviewPhotos(): List<android.net.Uri> {
        val photos = mutableListOf<android.net.Uri>()
        try {
            val projection = arrayOf(MediaStore.Images.Media._ID)
            val selection = "${MediaStore.Images.Media.RELATIVE_PATH} = ? AND ${MediaStore.Images.Media.MIME_TYPE} IN (?, ?)"
            contentResolver.query(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, projection, selection, arrayOf("Pictures/Smart Cam/", "image/jpeg", "image/heic"), "${MediaStore.Images.Media.DATE_ADDED} DESC, ${MediaStore.Images.Media._ID} DESC")?.use { cursor ->
                while (cursor.moveToNext()) photos.add(android.content.ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)))
            }
        } catch (_: Exception) { }
        val hiddenSources = getPreferences(MODE_PRIVATE).all.filterKeys { it.startsWith("source_") }.values.filterIsInstance<String>().toSet()
        photos.removeAll { it.toString() in hiddenSources }
        lastPhoto?.let { if (!photos.contains(it) && it.toString() !in hiddenSources) photos.add(0, it) }
        return photos
    }
    private fun hideReviewSource(photo: android.net.Uri, source: android.net.Uri) {
        if (source.scheme != "content") return
        var copy: java.io.File? = null
        try {
            val directory = java.io.File(filesDir, "review-sources")
            if (!directory.exists() && !directory.mkdirs()) return
            copy = java.io.File.createTempFile("source-", ".jpg", directory)
            contentResolver.openInputStream(source)!!.use { input -> java.io.FileOutputStream(copy).use { output -> input.copyTo(output); output.fd.sync() } }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(copy.absolutePath, bounds)
            if (copy.length() == 0L || bounds.outWidth <= 0 || bounds.outHeight <= 0) return
            val prefs = getPreferences(MODE_PRIVATE); val key = "source_" + photo.lastPathSegment
            if (prefs.getString(key, null) != source.toString()) return
            if (prefs.edit().putString(key, android.net.Uri.fromFile(copy).toString()).commit()) {
                copy = null
                try { contentResolver.delete(source, null, null) } catch (_: Exception) { }
            }
        } catch (_: Exception) { } finally { copy?.delete() }
    }
    private fun sourceFor(uri: android.net.Uri): android.net.Uri = getPreferences(MODE_PRIVATE).getString("source_" + uri.lastPathSegment, null)?.let { android.net.Uri.parse(it) } ?: uri
    private fun rawFor(uri: android.net.Uri): android.net.Uri? = getPreferences(MODE_PRIVATE).getString("raw_" + uri.lastPathSegment, null)?.let { android.net.Uri.parse(it) }
    private fun readLook(key: String): PhotoLook? = try { getPreferences(MODE_PRIVATE).getString(key, null)?.let { PhotoLook.fromJson(JSONObject(it)) } } catch (_: Exception) { null }
    private fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
    private fun currentLook(): PhotoLook {
        val prefs = getPreferences(MODE_PRIVATE)
        return if (prefs.getString("lookDay", "") == todayKey()) readLook("temporaryLook") ?: readLook("defaultLook") ?: PhotoLook() else readLook("defaultLook") ?: PhotoLook()
    }
    private fun setDefaultLook(look: PhotoLook) {
        portraitColor = look.base
        getPreferences(MODE_PRIVATE).edit().putString("defaultLook", look.json().toString()).putString("portraitColor", look.base).putBoolean("cleanPixelDefault", true).remove("temporaryLook").remove("lookDay").remove("lookAnchorLat").remove("lookAnchorLon").remove("lookAnchorAccuracy").apply()
    }
    private fun rememberLook(look: PhotoLook) {
        val prefs = getPreferences(MODE_PRIVATE)
        val newSession = !prefs.contains("temporaryLook") || prefs.getString("lookDay", "") != todayKey()
        val edit = prefs.edit().putString("temporaryLook", look.json().toString()).putString("lookDay", todayKey())
        if (newSession) edit.remove("lookAnchorLat").remove("lookAnchorLon").remove("lookAnchorAccuracy")
        edit.apply()
        if (prefs.getBoolean("lookResetByLocation", true)) {
            if (hasLocationPermission()) { lookLocation()?.let { updateLookLocation(it) }; startLocationUpdates() }
            else if (!prefs.getBoolean("lookLocationAsked", false)) {
                prefs.edit().putBoolean("lookLocationAsked", true).apply()
                android.app.AlertDialog.Builder(this).setTitle("Reset color when you move?").setMessage("Allow location so temporary color adjustments can reset after a significant move. Location is not added to photos unless you enable that separately.").setNegativeButton("Not now", null).setPositiveButton("Allow") { _, _ -> lookLocationPermission.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)) }.show()
            }
        }
    }
    private fun savedLooks(): JSONObject = try { JSONObject(getPreferences(MODE_PRIVATE).getString("savedLooks", "{}") ?: "{}") } catch (_: Exception) { JSONObject() }
    private fun saveNamedLook(look: PhotoLook) {
        val name = EditText(this).apply { hint = "Preset name"; setSingleLine() }
        android.app.AlertDialog.Builder(this).setTitle("Save preset").setView(name).setNegativeButton("Cancel", null).setPositiveButton("Save") { _, _ ->
            val title = name.text.toString().trim().take(60)
            if (title.isBlank()) toast("Enter a preset name") else {
                val saved = savedLooks(); saved.put(title, look.json())
                getPreferences(MODE_PRIVATE).edit().putString("savedLooks", saved.toString()).apply(); toast("Preset saved")
            }
        }.show()
    }
    private fun chooseNamedLook(onSelect: (PhotoLook, String) -> Unit) {
        val saved = savedLooks(); val names = saved.keys().asSequence().toList().sorted()
        if (names.isEmpty()) { toast("Save a custom preset first"); return }
        android.app.AlertDialog.Builder(this).setTitle("Choose preset").setItems(names.toTypedArray()) { _, which -> onSelect(PhotoLook.fromJson(saved.optJSONObject(names[which])), names[which]) }.setNegativeButton("Cancel", null).show()
    }
    private fun exportReview(uri: android.net.Uri, look: PhotoLook, heic: Boolean): android.net.Uri? {
        var jpeg: java.io.File? = null; var encoded: java.io.File? = null; var target: android.net.Uri? = null
        var source: Bitmap? = null; var output: Bitmap? = null
        try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
            val runtime = Runtime.getRuntime(); val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0 || bounds.outWidth.toLong() * bounds.outHeight * 8L > available * 3 / 4) return null
            val exif = contentResolver.openInputStream(uri)!!.use { ExifInterface(it) }
            source = contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) } ?: return null
            output = PhotoLookRenderer.render(source, look)
            jpeg = java.io.File.createTempFile("review-", ".jpg", cacheDir)
            jpeg.outputStream().use { if (!output.compress(Bitmap.CompressFormat.JPEG, 97, it)) throw java.io.IOException("JPEG encoding failed") }
            output.recycle(); output = null; source.recycle(); source = null
            val outExif = ExifInterface(jpeg.absolutePath)
            for (tag in listOf(ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS, ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF, ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE)) exif.getAttribute(tag)?.let { outExif.setAttribute(tag, it) }
            outExif.saveAttributes()
            val file = if (heic) { encoded = java.io.File.createTempFile("review-", ".heic", cacheDir); if (!HeicEncoder.encode(jpeg, encoded)) return null; encoded } else jpeg
            val name = "SmartCam_edit_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()) + if (heic) ".heic" else ".jpg"
            val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME,name); put(MediaStore.Images.Media.MIME_TYPE, if (heic) "image/heic" else "image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/Smart Cam"); put(MediaStore.Images.Media.IS_PENDING,1) }
            target = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return null
            contentResolver.openOutputStream(target, "w")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            if (contentResolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING,0) }, null,null) != 1) throw java.io.IOException("Could not publish")
            val result = target
            target = null
            return result
        } catch (_: Exception) { return null } catch (_: OutOfMemoryError) { return null }
        finally { source?.recycle(); output?.recycle(); jpeg?.delete(); encoded?.delete(); target?.let { try { contentResolver.delete(it,null,null) } catch (_: Exception) {} } }
    }
    private fun openGallery(zoomOnOpen: Boolean = false, reviewUri: android.net.Uri? = null) {
        if (photoViewer != null) return
        if (reviewUri == null && pendingPhotoSequence != null) { showPendingPhoto(); return }
        lookLocation()?.let { updateLookLocation(it) }
        val prefs = getPreferences(MODE_PRIVATE)
        if (reviewUri == null && prefs.getBoolean("lastMediaVideo", false)) {
            val video = prefs.getString("lastMedia", null)?.let { android.net.Uri.parse(it) }
            if (video == null) { toast("Last video is unavailable"); return }
            try {
                contentResolver.openFileDescriptor(video, "r")?.close() ?: throw IllegalStateException("Video unavailable")
                startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
            } catch (_: Exception) { toast("Cannot open last video; check that a video player is installed") }
            return
        }
        val photos = reviewPhotos()
        val uri = reviewUri ?: lastPhoto ?: photos.firstOrNull() ?: run { toast("No photo taken yet"); return }
        val photoIndex = photos.indexOf(uri)
        try {
            contentResolver.openInputStream(uri)?.close() ?: throw IllegalStateException("Photo unavailable")
            val viewer = FrameLayout(this).apply { setBackgroundColor(Color.BLACK); isClickable = true; isFocusable = true }
            val picture = ImageView(this).apply { scaleType = ImageView.ScaleType.FIT_CENTER; contentDescription = "Last photo; double tap to zoom, pinch to zoom and drag to move" }
            var zoom = 1f; var lastX = 0f; var lastY = 0f; var startX = 0f; var startY = 0f
            val hasRaw = rawFor(uri) != null
            var look = if (hasRaw) readLook("appliedLook_" + uri.lastPathSegment) ?: currentLook() else PhotoLook()
            var savedLook = look
            var saveButton: View? = null
            var originalPreview: Bitmap? = null
            val renderGeneration = java.util.concurrent.atomic.AtomicInteger(0)
            var renderRequest: Runnable? = null
            var extraPreview: ImageView? = null
            var faceCenter: PointF? = null
            var zoomWhenDetected = zoomOnOpen
            fun imageBounds(): RectF? {
                val drawable = picture.drawable ?: return null
                return RectF(0f, 0f, drawable.intrinsicWidth.toFloat(), drawable.intrinsicHeight.toFloat()).also { picture.imageMatrix.mapRect(it) }
            }
            fun constrain() {
                val rect = imageBounds() ?: return
                val maxX = maxOf(0f, (rect.width() * zoom - picture.width) / 2f)
                val maxY = maxOf(0f, (rect.height() * zoom - picture.height) / 2f)
                picture.translationX = picture.translationX.coerceIn(-maxX, maxX)
                picture.translationY = picture.translationY.coerceIn(-maxY, maxY)
            }
            fun toggleZoom() {
                if (zoom > 1.01f) {
                    zoom = 1f; picture.scaleX = 1f; picture.scaleY = 1f; picture.translationX = 0f; picture.translationY = 0f
                } else {
                    val rect = imageBounds() ?: return
                    val target = faceCenter ?: PointF(.5f, .5f)
                    val x = rect.left + rect.width() * target.x; val y = rect.top + rect.height() * target.y
                    zoom = 2.5f; picture.scaleX = zoom; picture.scaleY = zoom
                    picture.translationX = (picture.width / 2f - x) * zoom
                    picture.translationY = (picture.height / 2f - y) * zoom
                    constrain()
                }
            }
            val gestures = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
                override fun onDown(e: MotionEvent): Boolean = true
                override fun onDoubleTap(e: MotionEvent): Boolean { zoomWhenDetected = false; toggleZoom(); return true }
            })
            val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: ScaleGestureDetector): Boolean { zoomWhenDetected = false; val next = (zoom * detector.scaleFactor).coerceIn(1f, 5f); val factor = next / zoom; picture.translationX = (picture.translationX - (detector.focusX - picture.width / 2f)) * factor + (detector.focusX - picture.width / 2f); picture.translationY = (picture.translationY - (detector.focusY - picture.height / 2f)) * factor + (detector.focusY - picture.height / 2f); zoom = next; picture.scaleX = zoom; picture.scaleY = zoom; constrain(); return true }
            })
            picture.setOnTouchListener { _, event -> gestures.onTouchEvent(event); scale.onTouchEvent(event); when (event.actionMasked) { MotionEvent.ACTION_DOWN -> { lastX = event.rawX; lastY = event.rawY; startX = event.rawX; startY = event.rawY }; MotionEvent.ACTION_MOVE -> { if (!scale.isInProgress && event.pointerCount == 1 && zoom > 1f) { picture.translationX += event.rawX - lastX; picture.translationY += event.rawY - lastY; constrain() }; lastX = event.rawX; lastY = event.rawY }; MotionEvent.ACTION_POINTER_UP -> { lastX = event.rawX; lastY = event.rawY }; MotionEvent.ACTION_UP -> { val dx = event.rawX - startX; val dy = event.rawY - startY; if (zoom <= 1.01f && kotlin.math.abs(dx) > dp(70) && kotlin.math.abs(dx) > kotlin.math.abs(dy) * 1.5f) { val next = photoIndex + if (dx > 0) 1 else -1; if (next in photos.indices) { closePhotoViewer(); openGallery(reviewUri = photos[next]) } else toast("No more photos") } } }; true }
            viewer.addView(picture, FrameLayout.LayoutParams(-1, -1))
            val back = iconAction(R.drawable.ic_back, "Back to camera") { closePhotoViewer() }
            viewer.addView(back, FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP or Gravity.LEFT).apply { setMargins(dp(12), dp(12), 0, 0) })
            val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(8),dp(8),dp(8),dp(8)); background = pill(0xDD080D14.toInt(),24f) }
            panel.addView(TextView(this).apply { text = "Saved  ·  ${if (photoIndex >= 0) photoIndex + 1 else 1} / ${photos.size}  ·  ${if (rawFor(uri) != null) "RAW + photo" else "Photo"}  ·  Swipe to browse"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; textSize = 12f })
            val originalUri = sourceFor(uri)
            val selectedLabel = TextView(this).apply { text = if (hasRaw) "Color: ${look.base}" else "Original photo"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; textSize = 12f }
            panel.addView(selectedLabel)
            fun renderLook() {
                // Save only appears once a different look/preset is chosen.
                saveButton?.visibility = if (look != savedLook) View.VISIBLE else View.GONE
                val original = originalPreview ?: return
                val generation = renderGeneration.incrementAndGet(); val snapshot = look
                renderRequest?.let { main.removeCallbacks(it) }
                val request = Runnable {
                    displayExecutor.execute {
                        if (generation != renderGeneration.get()) return@execute
                        val rendered = try { PhotoLookRenderer.render(original, snapshot) } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                        main.post {
                            if (photoViewer === viewer && generation == renderGeneration.get() && rendered != null) { picture.setImageBitmap(rendered); extraPreview?.setImageBitmap(rendered) }
                            else rendered?.recycle()
                        }
                    }
                }
                renderRequest = request; main.postDelayed(request, 80)
            }
            fun selectLook(value: PhotoLook) { look = value; rememberLook(look); selectedLabel.text = "Color: ${look.base}${if (look != PhotoLook(base = look.base)) " + Custom" else ""}"; renderLook() }
            run {
                resetLookInViewer = { look = readLook("defaultLook") ?: PhotoLook(); selectedLabel.text = "Color: ${look.base}"; renderLook() }
                val styles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                for (style in arrayOf("Natural", "iPhone", "Pixel")) styles.addView(action(style, "Preview $style coloring") { selectLook(PhotoLook(base = style)) }, LinearLayout.LayoutParams(dp(84),dp(48)))
                styles.addView(iconAction(R.drawable.ic_tune, "Custom color") {
                    val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16),dp(8),dp(16),dp(8)) }
                    val sample = ZoomablePhotoView(this).apply { setBackgroundColor(Color.BLACK); setImageDrawable(picture.drawable) }
                    extraPreview = sample
                    content.addView(TextView(this).apply { text = "Base look"; textSize = 12f })
                    val baseChoices = arrayOf("Natural", "iPhone", "Pixel")
                    var previousCustomBase = look.base
                    val baseSpinner = Spinner(this).apply { adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, baseChoices); setSelection(baseChoices.indexOf(look.base).coerceAtLeast(0)) }
                    baseSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener { override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {}; override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) { val base = baseChoices[position]; if (base != previousCustomBase) { previousCustomBase = base; selectLook(look.copy(base = base)) } } }
                    content.addView(baseSpinner)
                    content.addView(TextView(this).apply { text = "Adjustments use the JPEG preview; the DNG stays unchanged."; textSize = 12f })
                    fun slider(label: String, min: Int, max: Int, value: Int, update: (Int) -> PhotoLook) {
                        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
                        val heading = TextView(this).apply { text = "$label: $value"; setPadding(0,dp(4),0,0) }
                        val seek = SeekBar(this).apply { this.max = max-min; progress = value-min; contentDescription = label }
                        row.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
                        row.addView(iconAction(R.drawable.ic_reset, "Reset $label") { seek.progress = -min; heading.text = "$label: 0"; selectLook(update(0)) }, LinearLayout.LayoutParams(dp(44), dp(44)))
                        content.addView(row)
                        seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                            override fun onStartTrackingTouch(s: SeekBar?) {}
                            override fun onStopTrackingTouch(s: SeekBar?) {}
                            override fun onProgressChanged(s: SeekBar?, progress: Int, fromUser: Boolean) { if (fromUser) { val v = progress+min; heading.text = "$label: $v"; selectLook(update(v)) } }
                        }); content.addView(seek)
                    }
                    slider("Color temperature",-100,100,look.temperature) { look.copy(temperature = it) }
                    slider("White balance tint",-100,100,look.tint) { look.copy(tint = it) }
                    slider("Exposure",-100,100,look.exposure) { look.copy(exposure = it) }
                    slider("Contrast",-100,100,look.contrast) { look.copy(contrast = it) }
                    slider("Saturation",-100,100,look.saturation) { look.copy(saturation = it) }
                    slider("Sharpening",0,100,look.sharpen) { look.copy(sharpen = it) }
                    val controls = ScrollView(this).apply { addView(content) }
                    val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                    layout.addView(sample, LinearLayout.LayoutParams(-1, minOf(dp(250), resources.displayMetrics.heightPixels * 3 / 10)))
                    layout.addView(TextView(this).apply { text = "Pinch or double tap the photo to zoom; drag to move"; gravity = Gravity.CENTER; textSize = 12f }, LinearLayout.LayoutParams(-1, -2))
                    layout.addView(controls, LinearLayout.LayoutParams(-1, 0, 1f))
                    val dialog = android.app.AlertDialog.Builder(this).setTitle("Custom color").setView(layout).setPositiveButton("Done", null).setNeutralButton("Save preset", null).create()
                    dialog.setOnShowListener { dialog.window?.setLayout(-1, (resources.displayMetrics.heightPixels * .9f).toInt()); dialog.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).setOnClickListener { saveNamedLook(look) } }
                    dialog.setOnDismissListener { extraPreview = null }
                    dialog.show()
                }, LinearLayout.LayoutParams(dp(48),dp(48)).apply { marginStart = dp(6) })
                panel.addView(styles)
                val presetActions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
                val iconSize = LinearLayout.LayoutParams(dp(48),dp(48)).apply { setMargins(dp(6),dp(4),dp(6),dp(4)) }
                presetActions.addView(iconAction(R.drawable.ic_palette, "Saved presets") { chooseNamedLook { value, _ -> selectLook(value) } }, iconSize)
                presetActions.addView(iconAction(R.drawable.ic_star, "Use this look for future photos") { setDefaultLook(look); toast("Default saved") }, LinearLayout.LayoutParams(iconSize))
                presetActions.addView(iconAction(R.drawable.ic_reset, "Clear default look") { getPreferences(MODE_PRIVATE).edit().remove("defaultLook").remove("temporaryLook").remove("lookDay").putString("portraitColor", "Natural").apply(); portraitColor = "Natural"; look = PhotoLook(); selectedLabel.text = "Color: Natural"; renderLook(); toast("Default cleared") }, LinearLayout.LayoutParams(iconSize))
                panel.addView(presetActions)
            }
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
            stackDirectory(uri)?.let { directory ->
                panel.addView(action("Stack options", "Edit stack or finish with this photo") {
                    android.app.AlertDialog.Builder(this).setTitle("Photo stack")
                        .setItems(arrayOf("Compare shots / remove object", "Use combined photo as final")) { _, which ->
                            if (which == 0) compareStackShots(uri, directory) else finishStackChoice(uri, directory)
                        }.setNegativeButton("Cancel", null).show()
                })
            }
            val save = iconAction(R.drawable.ic_save, "Save with the chosen preset") { }.apply { background = pill(0xFFD3E3FF.toInt(), 24f); setColorFilter(0xFF182338.toInt()) }
            save.setOnClickListener {
                val heic = photoFormat == "HEIC"; val selectedLook = look
                save.isEnabled = false; toast("Saving ${if (heic) "HEIC" else "JPEG"}…")
                beautyExecutor.execute { val saved = exportReview(originalUri, selectedLook, heic); main.post { if (!isDestroyed) { save.isEnabled = true; if (saved != null) { savedLook = selectedLook; save.visibility = if (look != savedLook) View.VISIBLE else View.GONE }; toast(if (saved != null) "Saved to Pictures/Smart Cam" else "Could not save photo") } } }
            }
            save.visibility = View.GONE; saveButton = save
            fun actionSize() = LinearLayout.LayoutParams(dp(52),dp(52)).apply { setMargins(dp(8),0,dp(8),0) }
            actions.setPadding(0,dp(6),0,0)
            actions.addView(save, actionSize())
            actions.addView(iconAction(R.drawable.ic_crop, "Crop photo") { openCropEditor(uri) }, actionSize())
            actions.addView(iconAction(R.drawable.ic_share, "Share photo") { sharePhoto(uri) }, actionSize())
            actions.addView(iconAction(R.drawable.ic_delete, "Delete photo") { confirmDeletePhoto(uri) }, actionSize())
            panel.addView(actions)
            viewer.addView(panel, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = dp(16) })
            photoViewer = viewer
            cameraRoot.addView(viewer, FrameLayout.LayoutParams(-1, -1)); loadDisplayImage(originalUri, picture) {
                val bitmap = (picture.drawable as? android.graphics.drawable.BitmapDrawable)?.bitmap
                originalPreview = bitmap
                if (hasRaw) renderLook()
                if (bitmap == null) { if (zoomWhenDetected) { zoomWhenDetected = false; toggleZoom() } }
                else {
                    // The displayed bitmap is already oriented, so face coordinates match the viewer.
                    detector.process(InputImage.fromBitmap(bitmap, 0)).addOnCompleteListener { task ->
                        if (photoViewer === viewer && picture.isAttachedToWindow) {
                            val face = if (task.isSuccessful) task.result?.maxByOrNull { it.boundingBox.width().toLong() * it.boundingBox.height() } else null
                            faceCenter = face?.boundingBox?.let { PointF(it.exactCenterX() / bitmap.width, it.exactCenterY() / bitmap.height) }
                            if (face != null || !aiEnabled) { if (zoomWhenDetected) { zoomWhenDetected = false; toggleZoom() } }
                            else displayExecutor.execute {
                                val area = try { AnimalFinder.find(bitmap).firstOrNull()?.let { it.head ?: it.body } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
                                main.post { if (photoViewer === viewer && picture.isAttachedToWindow) {
                                    if (area != null) faceCenter = PointF(area.exactCenterX() / bitmap.width, area.exactCenterY() / bitmap.height)
                                    if (zoomWhenDetected) { zoomWhenDetected = false; toggleZoom() }
                                } }
                            }
                        }
                    }
                }
            }
        } catch (_: Exception) { toast("Last photo is unavailable") }
    }
    private inner class CropView(context: android.content.Context, val bitmap: Bitmap) : View(context) {
        private val imageRect = RectF()
        private val selection = RectF(.1f, .1f, .9f, .9f)
        private val shade = Paint().apply { color = 0x99000000.toInt() }
        private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.STROKE; strokeWidth = dp(2).toFloat() }
        private val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
        private var drag = -1; private var previousX = 0f; private var previousY = 0f
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val ratio = minOf(width.toFloat() / bitmap.width, height.toFloat() / bitmap.height)
            val w = bitmap.width * ratio; val h = bitmap.height * ratio
            imageRect.set((width - w) / 2, (height - h) / 2, (width + w) / 2, (height + h) / 2)
            canvas.drawBitmap(bitmap, null, imageRect, Paint(Paint.FILTER_BITMAP_FLAG))
            val r = RectF(imageRect.left + selection.left*w, imageRect.top + selection.top*h, imageRect.left + selection.right*w, imageRect.top + selection.bottom*h)
            canvas.drawRect(imageRect.left,imageRect.top,imageRect.right,r.top,shade); canvas.drawRect(imageRect.left,r.bottom,imageRect.right,imageRect.bottom,shade)
            canvas.drawRect(imageRect.left,r.top,r.left,r.bottom,shade); canvas.drawRect(r.right,r.top,imageRect.right,r.bottom,shade)
            canvas.drawRect(r,border)
            for (x in listOf(r.left,r.right)) for (y in listOf(r.top,r.bottom)) canvas.drawCircle(x,y,dp(7).toFloat(),handle)
        }
        override fun onTouchEvent(event: MotionEvent): Boolean {
            if (imageRect.width() <= 0 || imageRect.height() <= 0) return false
            val x = ((event.x - imageRect.left) / imageRect.width()).coerceIn(0f, 1f)
            val y = ((event.y - imageRect.top) / imageRect.height()).coerceIn(0f, 1f)
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val corners = listOf(selection.left to selection.top, selection.right to selection.top, selection.left to selection.bottom, selection.right to selection.bottom)
                    val nearest = corners.indices.minByOrNull { i -> val dx = (x-corners[i].first)*imageRect.width(); val dy = (y-corners[i].second)*imageRect.height(); dx*dx+dy*dy } ?: 0
                    val dx = (x-corners[nearest].first)*imageRect.width(); val dy = (y-corners[nearest].second)*imageRect.height()
                    drag = if (dx*dx+dy*dy < dp(48)*dp(48)) nearest else if (selection.contains(x,y)) 4 else -1
                    previousX = x; previousY = y; return drag >= 0
                }
                MotionEvent.ACTION_MOVE -> {
                    when (drag) {
                        0 -> { selection.left = x.coerceAtMost(selection.right-.05f); selection.top = y.coerceAtMost(selection.bottom-.05f) }
                        1 -> { selection.right = x.coerceAtLeast(selection.left+.05f); selection.top = y.coerceAtMost(selection.bottom-.05f) }
                        2 -> { selection.left = x.coerceAtMost(selection.right-.05f); selection.bottom = y.coerceAtLeast(selection.top+.05f) }
                        3 -> { selection.right = x.coerceAtLeast(selection.left+.05f); selection.bottom = y.coerceAtLeast(selection.top+.05f) }
                        4 -> { val dx = (x-previousX).coerceIn(-selection.left,1f-selection.right); val dy = (y-previousY).coerceIn(-selection.top,1f-selection.bottom); selection.offset(dx,dy) }
                    }
                    previousX = x; previousY = y; invalidate(); return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { drag = -1; return true }
            }; return true
        }
        fun cropBounds(): Rect { val left = (selection.left*bitmap.width).toInt().coerceIn(0, bitmap.width-1); val top = (selection.top*bitmap.height).toInt().coerceIn(0, bitmap.height-1); val right = (selection.right*bitmap.width).toInt().coerceIn(left+1, bitmap.width); val bottom = (selection.bottom*bitmap.height).toInt().coerceIn(top+1, bitmap.height); return Rect(left,top,right,bottom) }
    }
    private fun openCropEditor(uri: android.net.Uri) {
        if (cropEditor != null) return
        val placeholder = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        cropEditor = placeholder; cameraRoot.addView(placeholder, FrameLayout.LayoutParams(-1,-1))
        val message = TextView(this).apply { text = "Loading photo…"; setTextColor(Color.WHITE); gravity = Gravity.CENTER }; placeholder.addView(message, FrameLayout.LayoutParams(-1,-1))
        beautyExecutor.execute {
            val bitmap = try { ImageDecoder.decodeBitmap(ImageDecoder.createSource(contentResolver, uri)) { decoder, info, _ ->
                val runtime = Runtime.getRuntime(); val available = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
                if (info.size.width.toLong() * info.size.height * 8L > available * 3L / 4L) throw IllegalStateException("Photo exceeds available memory")
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            } } catch (_: Exception) { null } catch (_: OutOfMemoryError) { null }
            main.post {
                if (cropEditor !== placeholder || isDestroyed) return@post
                if (bitmap == null) { closeCropEditor(); toast("Could not load photo for cropping; it may be too large for available memory"); return@post }
                placeholder.removeAllViews()
                val layout = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(Color.BLACK) }
                val heading = TextView(this).apply { text = "Drag the corners or move the crop area"; setTextColor(Color.WHITE); gravity = Gravity.CENTER; setPadding(dp(8),dp(10),dp(8),dp(10)) }; layout.addView(heading)
                val crop = CropView(this, bitmap); layout.addView(crop, LinearLayout.LayoutParams(-1,0,1f))
                val bar = LinearLayout(this).apply { gravity = Gravity.CENTER; setPadding(dp(8),dp(8),dp(8),dp(8)) }
                bar.addView(action("Cancel", "Cancel crop") { closeCropEditor() }, LinearLayout.LayoutParams(dp(110),dp(52)))
                val save = action("Save", "Save cropped photo") { }; bar.addView(save,LinearLayout.LayoutParams(dp(140),dp(52)).apply { marginStart = dp(12) })
                save.setOnClickListener { val bounds = crop.cropBounds(); save.isEnabled = false; save.text = "Saving…"; beautyExecutor.execute { val saved = saveCrop(uri,bitmap,bounds); main.post { if (cropEditor === placeholder && !isDestroyed) { if (saved == null) { save.isEnabled = true; save.text = "Save"; toast("Could not save cropped photo") } else { closeCropEditor(); closePhotoViewer(); lastPhoto = saved; getPreferences(MODE_PRIVATE).edit().putString("lastPhoto",saved.toString()).apply(); openGallery() } } } } }
                layout.addView(bar); placeholder.addView(layout, FrameLayout.LayoutParams(-1,-1))
            }
        }
    }
    private fun closeCropEditor() { cropEditor?.let { cameraRoot.removeView(it) }; cropEditor = null }
    private fun saveCrop(original: android.net.Uri, bitmap: Bitmap, bounds: Rect): android.net.Uri? {
        var edited: java.io.File? = null
        try {
            edited = java.io.File.createTempFile("crop-", ".jpg", cacheDir)
            val cropped = Bitmap.createBitmap(bitmap,bounds.left,bounds.top,bounds.width(),bounds.height())
            edited.outputStream().use { if (!cropped.compress(Bitmap.CompressFormat.JPEG,95,it)) throw java.io.IOException("JPEG encoding failed") }
            if (cropped !== bitmap) cropped.recycle()
            val originalExif = contentResolver.openInputStream(original)!!.use { ExifInterface(it) }
            val exif = ExifInterface(edited.absolutePath)
            val tags = listOf(ExifInterface.TAG_DATETIME,ExifInterface.TAG_DATETIME_ORIGINAL,ExifInterface.TAG_DATETIME_DIGITIZED,ExifInterface.TAG_MAKE,ExifInterface.TAG_MODEL,ExifInterface.TAG_EXPOSURE_TIME,ExifInterface.TAG_F_NUMBER,ExifInterface.TAG_ISO_SPEED_RATINGS,ExifInterface.TAG_FOCAL_LENGTH,ExifInterface.TAG_GPS_LATITUDE,ExifInterface.TAG_GPS_LATITUDE_REF,ExifInterface.TAG_GPS_LONGITUDE,ExifInterface.TAG_GPS_LONGITUDE_REF,ExifInterface.TAG_GPS_ALTITUDE,ExifInterface.TAG_GPS_ALTITUDE_REF,ExifInterface.TAG_GPS_TIMESTAMP,ExifInterface.TAG_GPS_DATESTAMP,ExifInterface.TAG_FLASH,ExifInterface.TAG_WHITE_BALANCE)
            for (tag in tags) originalExif.getAttribute(tag)?.let { exif.setAttribute(tag,it) }
            exif.setAttribute(ExifInterface.TAG_ORIENTATION,ExifInterface.ORIENTATION_NORMAL.toString()); exif.saveAttributes()
            if (contentResolver.getType(original) == "image/heic" || contentResolver.getType(original) == "image/heif") {
                val heic = java.io.File.createTempFile("crop-", ".heic", cacheDir)
                try { if (!HeicEncoder.encode(edited,heic)) return null; if (!EditRecovery.replace(applicationContext,original,heic)) { if (!EditRecovery.recover(applicationContext)) recoveringEdit = true; return null } } finally { heic.delete() }
            } else if (!EditRecovery.replace(applicationContext, original, edited)) { if (!EditRecovery.recover(applicationContext)) recoveringEdit = true; return null }
            try { contentResolver.update(original, ContentValues().apply { put(MediaStore.Images.Media.WIDTH,bounds.width()); put(MediaStore.Images.Media.HEIGHT,bounds.height()) },null,null) } catch (_: Exception) { }
            return original
        } catch (e: Exception) { android.util.Log.e("SmartCamCrop", "Could not save crop", e); return null } catch (e: OutOfMemoryError) { android.util.Log.e("SmartCamCrop", "Crop exceeded memory", e); return null } finally { edited?.delete() }
    }
    private fun sharePhoto(uri: android.net.Uri) {
        try {
            val send = Intent(Intent.ACTION_SEND).setType(contentResolver.getType(uri) ?: "image/*").putExtra(Intent.EXTRA_STREAM, uri)
                .apply { clipData = android.content.ClipData.newRawUri("Photo", uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            startActivity(Intent.createChooser(send, "Share photo"))
        } catch (_: Exception) { toast("No app available to share this photo") }
    }
    private fun confirmDeletePhoto(uri: android.net.Uri) {
        android.app.AlertDialog.Builder(this).setTitle("Delete photo?").setMessage(if (rawFor(uri) != null) "Delete both the JPEG preview and its RAW original?" else if (stackDirectory(uri) != null) "This photo and its source shots will be permanently deleted." else "This photo will be permanently deleted.")
            .setNegativeButton("Cancel", null).setPositiveButton("Delete") { _, _ ->
                try {
                    val rawUri = rawFor(uri)
                    val sourceUri = sourceFor(uri); val stack = stackDirectory(uri)
                    if (rawUri != null && contentResolver.delete(rawUri, null, null) <= 0) { toast("Could not delete RAW original"); return@setPositiveButton }
                    if (contentResolver.delete(uri, null, null) > 0) {
                        if (sourceUri != uri) try { if (sourceUri.scheme == "file") { sourceUri.path?.let { java.io.File(it).delete() } } else contentResolver.delete(sourceUri, null, null) } catch (_: Exception) { toast("Could not delete original JPEG") }
                        getPreferences(MODE_PRIVATE).edit().remove("raw_" + uri.lastPathSegment).remove("source_" + uri.lastPathSegment).remove("appliedLook_" + uri.lastPathSegment).apply()
                        if (stack != null && stack.deleteRecursively()) getPreferences(MODE_PRIVATE).edit().remove("stack_" + uri.lastPathSegment).apply()
                        if (lastPhoto == uri) { lastPhoto = null; lastPhoto = reviewPhotos().firstOrNull(); getPreferences(MODE_PRIVATE).edit().putString("lastPhoto",lastPhoto?.toString()).putString("lastMedia",lastPhoto?.toString()).putBoolean("lastMediaVideo",false).apply() }
                        closePhotoViewer(); if (reviewPhotos().isNotEmpty()) openGallery(reviewUri = reviewPhotos().first())
                    } else toast("Could not delete photo")
                } catch (_: Exception) { toast("Could not delete photo") }
            }.show()
    }
    private fun closePhotoViewer() { resetLookInViewer = null; photoViewer?.let { cameraRoot.removeView(it) }; photoViewer = null; pendingPhotoViewer = null }
    override fun onSaveInstanceState(outState: Bundle) { outState.putBoolean("showingPhoto", photoViewer != null); outState.putInt("facing",facing); outState.putInt("flash",flash); outState.putFloat("zoom",camera?.cameraInfo?.zoomState?.value?.zoomRatio ?: 1f); super.onSaveInstanceState(outState) }
    private fun showDiagnostics() { val m = getSystemService(CAMERA_SERVICE) as CameraManager; val report = JSONObject().put("lastShutter", lastShutterLag).put("device",Build.MODEL).put("manufacturer",Build.MANUFACTURER).put("android",Build.VERSION.RELEASE); val lenses = JSONArray(); try { for(id in m.cameraIdList) { val c=m.getCameraCharacteristics(id); val map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP); val lens=JSONObject().put("id",id).put("facing",c.get(CameraCharacteristics.LENS_FACING)).put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)).put("focalLengths",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString()).put("apertures",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString()).put("sensorSize",c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.toString()).put("isoRange",c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.toString()).put("exposureTimeRangeNs",c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.toString()).put("capabilities",c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.joinToString()).put("jpegSizes",map?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.joinToString()); if(Build.VERSION.SDK_INT >= 28) lens.put("physicalCameraIds",c.physicalCameraIds.joinToString()); lenses.put(lens) }; report.put("cameras",lenses); openFileOutput("device-profile.json",MODE_PRIVATE).use { it.write(report.toString(2).toByteArray()) } } catch(e: Exception) { report.put("error",e.toString()) }; android.app.AlertDialog.Builder(this).setTitle("Camera diagnostics").setMessage(report.toString(2)).setPositiveButton("Share") { _,_ -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report.toString(2)),"Share diagnostics")) }.setNegativeButton("Close",null).show() }
    private fun toast(message: String) = Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (photoViewer == null && cropEditor == null && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) {
            if (event?.repeatCount == 0) {
                if (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP) requestCapture()
                else if (recordButton.isEnabled) toggleRecording()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }
    override fun onKeyUp(keyCode: Int, event: android.view.KeyEvent?): Boolean {
        if (photoViewer == null && cropEditor == null && (keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN)) return true
        return super.onKeyUp(keyCode, event)
    }
    override fun onResume() { super.onResume(); orientationListener?.let { if (it.canDetectOrientation()) it.enable() }; if ((locationEnabled || getPreferences(MODE_PRIVATE).getBoolean("lookResetByLocation", true)) && hasLocationPermission()) { startLocationUpdates(); lookLocation()?.let { updateLookLocation(it) } }; if (provider != null && videoNeedsRebind && !recordingActive) bindCamera(); drainPendingCapture(); gravityReady = false; levelSensor?.let { sensorManager.registerListener(levelListener, it, SensorManager.SENSOR_DELAY_UI) } }
    override fun onPause() { orientationListener?.disable(); sensorManager.unregisterListener(levelListener); (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(locationListener); super.onPause() }
    override fun onStop() { timerSeconds = 0; if (::timerButton.isInitialized) updateTimerButton(); countdownView?.let { it.animate().cancel(); cameraRoot.removeView(it) }; countdownView = null; pendingCapture = false; if (recordingActive) recording?.stop(); captureGeneration++; if(shutter.text != "●") { setShutterText("●"); isCapturing = false }; super.onStop() }
    override fun onDestroy() { (getSystemService(LOCATION_SERVICE) as LocationManager).removeUpdates(locationListener); captureGeneration++; provider?.unbindAll(); analysisExecutor.shutdown(); displayExecutor.shutdown(); beautyExecutor.execute { beautyDetector.close() }; beautyExecutor.shutdown(); detector.close(); labeler.close(); super.onDestroy() }
}
