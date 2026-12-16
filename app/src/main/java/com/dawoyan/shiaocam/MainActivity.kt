package com.dawoyan.shiaocam

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetectorOptions
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private lateinit var shutter: TextView
    private lateinit var flashButton: TextView
    private lateinit var timerButton: TextView
    private lateinit var exposure: SeekBar
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null
    private var facing = CameraSelector.LENS_FACING_BACK
    private var flash = ImageCapture.FLASH_MODE_OFF
    private var timerSeconds = 0
    private var lastAnalysis = 0L
    private var lastFocus = 0L
    private var isCapturing = false
    private var captureGeneration = 0
    private var lastPhoto: android.net.Uri? = null
    private val main = Handler(Looper.getMainLooper())
    private val analysisExecutor = Executors.newSingleThreadExecutor()
    private val detector = FaceDetection.getClient(FaceDetectorOptions.Builder().setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST).setMinFaceSize(.12f).build())
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startCamera() else status.text = "Camera permission is needed. Enable it in app settings." }
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun pill(color: Int, radius: Float = 24f, stroke: Int = Color.TRANSPARENT) = GradientDrawable().apply { setColor(color); cornerRadius = dp(radius.toInt()).toFloat(); if(stroke != Color.TRANSPARENT) setStroke(dp(2),stroke) }
    private fun action(text: String, description: String = text, block: () -> Unit) = TextView(this).apply {
        this.text = text; contentDescription = description; setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER
        setPadding(dp(14),dp(10),dp(14),dp(10)); background = pill(0x990F1823.toInt()); setOnClickListener { block() }
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK
        val root = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        preview = PreviewView(this).apply { scaleType = PreviewView.ScaleType.FILL_CENTER }; root.addView(preview, FrameLayout.LayoutParams(-1,-1))
        val top = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(14),dp(12),dp(14),0) }
        val brand = TextView(this).apply { text = "shiao-cam"; setTextColor(Color.WHITE); textSize = 19f; typeface = Typeface.DEFAULT_BOLD; setShadowLayer(4f,0f,1f,Color.BLACK) }
        top.addView(brand, LinearLayout.LayoutParams(0,-2,1f))
        flashButton = action("⚡ Off", "Flash") { flash = when(flash) { ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO; ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON; else -> ImageCapture.FLASH_MODE_OFF }; capture?.flashMode = flash; updateFlash() }; top.addView(flashButton)
        timerButton = action("◷ Off", "Self timer") { timerSeconds = when(timerSeconds) { 0 -> 3; 3 -> 10; else -> 0 }; timerButton.text = if(timerSeconds == 0) "◷ Off" else "◷ ${timerSeconds}s" }; top.addView(timerButton)
        top.addView(action("⋮", "Camera diagnostics") { showDiagnostics() }); root.addView(top,FrameLayout.LayoutParams(-1,-2,Gravity.TOP))
        val bottom = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(dp(18),dp(8),dp(18),dp(24)); background = pill(0xBB080D14.toInt(),0f) }
        status = TextView(this).apply { text = "Starting camera…"; setTextColor(0xFFB6E9DC.toInt()); textSize = 13f; gravity = Gravity.CENTER; setPadding(0,0,0,dp(4)) }; bottom.addView(status)
        val exposureRow = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        exposureRow.addView(TextView(this).apply { text = "−  ☼"; setTextColor(Color.WHITE) })
        exposure = SeekBar(this).apply { max = 100; progress = 50; contentDescription = "Exposure compensation" }
        exposure.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {} ; override fun onStopTrackingTouch(s: SeekBar?) {} ; override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) camera?.let { c -> val state = c.cameraInfo.exposureState; val r = state.exposureCompensationRange; if(state.isExposureCompensationSupported) c.cameraControl.setExposureCompensationIndex(r.lower + (r.upper-r.lower)*p/100) } } })
        exposureRow.addView(exposure,LinearLayout.LayoutParams(0,dp(38),1f)); exposureRow.addView(TextView(this).apply { text = "+"; setTextColor(Color.WHITE) }); bottom.addView(exposureRow)
        val zoomRow = LinearLayout(this).apply { gravity = Gravity.CENTER }
        for(z in listOf(1f,2f,3f)) zoomRow.addView(action("${z.toInt()}×", "Digital zoom ${z.toInt()} times") { camera?.let { c -> val state = c.cameraInfo.zoomState.value; if(state != null) c.cameraControl.setZoomRatio(z.coerceIn(state.minZoomRatio,state.maxZoomRatio)) } })
        bottom.addView(zoomRow)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(0,dp(12),0,0) }
        row.addView(action("▣", "Open last photo") { openGallery() },LinearLayout.LayoutParams(0,dp(60),1f))
        shutter = TextView(this).apply { contentDescription = "Take photo"; text = "●"; textSize = 55f; setTextColor(Color.WHITE); gravity = Gravity.CENTER; background = pill(0xFF253440.toInt(),50f,Color.WHITE); setOnClickListener { requestCapture() } }
        row.addView(shutter, LinearLayout.LayoutParams(dp(80),dp(80)).apply { setMargins(dp(22),0,dp(22),0) })
        row.addView(action("⟳", "Switch camera") { switchCamera() },LinearLayout.LayoutParams(0,dp(60),1f)); bottom.addView(row)
        root.addView(bottom,FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM)); setContentView(root)
        val scale = ScaleGestureDetector(this, object: ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { camera?.let { c -> val z = c.cameraInfo.zoomState.value ?: return true; c.cameraControl.setZoomRatio((z.zoomRatio*d.scaleFactor).coerceIn(z.minZoomRatio,z.maxZoomRatio)) }; return true } })
        var scaled = false
        preview.setOnTouchListener { _, event -> if(event.actionMasked == MotionEvent.ACTION_DOWN) scaled = false; if(event.pointerCount > 1) scaled = true; scale.onTouchEvent(event); if(event.actionMasked == MotionEvent.ACTION_UP && !scaled) { lastFocus = SystemClock.elapsedRealtime(); val point = preview.meteringPointFactory.createPoint(event.x,event.y); camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build()); status.text = "Focus set" }; true }
        if (ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }
    private fun updateFlash() { flashButton.text = when(flash) { ImageCapture.FLASH_MODE_AUTO -> "⚡ Auto"; ImageCapture.FLASH_MODE_ON -> "⚡ On"; else -> "⚡ Off" }; flashButton.alpha = if(camera?.cameraInfo?.hasFlashUnit() == true) 1f else .45f }
    private fun startCamera() { val future = ProcessCameraProvider.getInstance(this); future.addListener({ try { provider = future.get(); bindCamera() } catch(e: Exception) { status.text = "Camera unavailable: ${e.localizedMessage}" } }, ContextCompat.getMainExecutor(this)) }
    private fun bindCamera() { try { val p = provider ?: return; p.unbindAll(); val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }; val shot = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).setJpegQuality(95).setFlashMode(flash).build(); val analysis = ImageAnalysis.Builder().setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST).build(); analysis.setAnalyzer(analysisExecutor) { analyze(it) }; camera = p.bindToLifecycle(this,CameraSelector.Builder().requireLensFacing(facing).build(),pv,shot,analysis); capture = shot; exposure.isEnabled = camera?.cameraInfo?.exposureState?.isExposureCompensationSupported == true; updateFlash(); status.text = "Auto · Tap to focus" } catch(e: Exception) { capture = null; status.text = "Camera unavailable: ${e.localizedMessage}" } }
    @androidx.camera.core.ExperimentalGetImage
    private fun analyze(image: ImageProxy) {
        val now = SystemClock.elapsedRealtime()
        if(now - lastAnalysis < 1000) { image.close(); return }; lastAnalysis = now
        val media = image.image ?: run { image.close(); return }
        val y = image.planes[0].buffer; var total = 0L; var count = 0; val limit = y.limit(); var i = 0; while(i < limit) { total += y.get(i).toInt() and 255; count++; i += 1024 }; val brightness = if(count > 0) total / count else 128
        try { detector.process(InputImage.fromMediaImage(media,image.imageInfo.rotationDegrees)).addOnSuccessListener { faces ->
            val label = when { faces.isNotEmpty() && brightness < 45 -> "Face detected · Low light"; faces.isNotEmpty() -> "Face detected · Auto focus"; brightness < 45 -> "Low light · Hold steady"; else -> "Auto · Tap to focus" }
            status.text = label
            // CameraX maps a center-weighted metering point. Only move focus when the user has not recently focused manually.
            if(faces.isNotEmpty() && SystemClock.elapsedRealtime() - lastFocus > 5000) { val face = faces.maxByOrNull { it.boundingBox.width() * it.boundingBox.height() }; if(face != null) { val rotated = image.imageInfo.rotationDegrees == 90 || image.imageInfo.rotationDegrees == 270; val w = if(rotated) image.height.toFloat() else image.width.toFloat(); val h = if(rotated) image.width.toFloat() else image.height.toFloat(); var x = face.boundingBox.centerX() / w; val yy = face.boundingBox.centerY() / h; if(facing == CameraSelector.LENS_FACING_FRONT) x = 1f - x; val scale = maxOf(preview.width / w, preview.height / h); val px = x * w * scale - (w * scale - preview.width) / 2; val py = yy * h * scale - (h * scale - preview.height) / 2; val point = preview.meteringPointFactory.createPoint(px.coerceIn(0f,preview.width.toFloat()),py.coerceIn(0f,preview.height.toFloat())); camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build()); lastFocus = SystemClock.elapsedRealtime() } }
        }.addOnFailureListener { status.text = "Auto · Tap to focus" }.addOnCompleteListener { image.close() } } catch(e: Exception) { image.close() }
    }
    private fun switchCamera() { val p = provider ?: return; val target = if(facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK; val selector = CameraSelector.Builder().requireLensFacing(target).build(); if(!p.hasCamera(selector)) { toast("Camera unavailable"); return }; facing = target; bindCamera() }
    private fun requestCapture() { if(isCapturing || capture == null) return; if(timerSeconds == 0) { takePhoto(); return }; isCapturing = true; val generation = ++captureGeneration; fun tick(left: Int) { if(generation != captureGeneration || isFinishing || isDestroyed) return; if(left == 0) { isCapturing = false; shutter.text = "●"; takePhoto() } else { shutter.text = left.toString(); main.postDelayed({ tick(left-1) },1000) } }; tick(timerSeconds) }
    private fun takePhoto() { val shot = capture ?: return; if(isCapturing) return; isCapturing = true; shutter.alpha = .5f; val name = "shiao-cam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()); val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg"); put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg"); put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/shiao-cam") }; val output = ImageCapture.OutputFileOptions.Builder(contentResolver,MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values).build(); shot.takePicture(output,ContextCompat.getMainExecutor(this),object: ImageCapture.OnImageSavedCallback { override fun onImageSaved(result: ImageCapture.OutputFileResults) { isCapturing = false; shutter.alpha = 1f; lastPhoto = result.savedUri; toast("Photo saved") }; override fun onError(e: ImageCaptureException) { isCapturing = false; shutter.alpha = 1f; toast("Capture failed: ${e.message}") } }) }
    private fun openGallery() { try { val uri = lastPhoto; if(uri != null) startActivity(Intent(Intent.ACTION_VIEW,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) else startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)) } catch (e: Exception) { toast("No gallery app available") } }
    private fun showDiagnostics() { val m = getSystemService(CAMERA_SERVICE) as CameraManager; val report = JSONObject().put("device",Build.MODEL).put("manufacturer",Build.MANUFACTURER).put("android",Build.VERSION.RELEASE); val lenses = JSONArray(); try { for(id in m.cameraIdList) { val c=m.getCameraCharacteristics(id); val map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP); val lens=JSONObject().put("id",id).put("facing",c.get(CameraCharacteristics.LENS_FACING)).put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)).put("focalLengths",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString()).put("apertures",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString()).put("sensorSize",c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.toString()).put("isoRange",c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.toString()).put("exposureTimeRangeNs",c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.toString()).put("capabilities",c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.joinToString()).put("jpegSizes",map?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.joinToString()); if(Build.VERSION.SDK_INT >= 28) lens.put("physicalCameraIds",c.physicalCameraIds.joinToString()); lenses.put(lens) }; report.put("cameras",lenses); openFileOutput("device-profile.json",MODE_PRIVATE).use { it.write(report.toString(2).toByteArray()) } } catch(e: Exception) { report.put("error",e.toString()) }; android.app.AlertDialog.Builder(this).setTitle("Camera diagnostics").setMessage(report.toString(2)).setPositiveButton("Share") { _,_ -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report.toString(2)),"Share diagnostics")) }.setNegativeButton("Close",null).show() }
    private fun toast(message: String) = Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean { if((keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) && event?.repeatCount == 0) { requestCapture(); return true }; return super.onKeyDown(keyCode,event) }
    override fun onStop() { captureGeneration++; if(shutter.text != "●") { shutter.text = "●"; isCapturing = false }; super.onStop() }
    override fun onDestroy() { captureGeneration++; provider?.unbindAll(); analysisExecutor.shutdown(); detector.close(); super.onDestroy() }
}
