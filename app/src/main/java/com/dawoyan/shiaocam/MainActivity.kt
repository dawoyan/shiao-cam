package com.dawoyan.shiaocam

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.os.Build
import android.os.Bundle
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
import java.text.SimpleDateFormat
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : ComponentActivity() {
    private lateinit var preview: PreviewView
    private lateinit var status: TextView
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var provider: ProcessCameraProvider? = null
    private var facing = CameraSelector.LENS_FACING_BACK
    private var flash = ImageCapture.FLASH_MODE_OFF
    private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) startCamera() else status.text = "Camera permission is required. Reopen the app to try again." }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK; window.navigationBarColor = Color.BLACK
        val root = FrameLayout(this); root.setBackgroundColor(Color.BLACK)
        preview = PreviewView(this); root.addView(preview, FrameLayout.LayoutParams(-1,-1))
        val controls = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setBackgroundColor(0x99000000.toInt()) }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER }
        fun button(label: String, action: (Button)->Unit): Button = Button(this).apply { text = label; isAllCaps = false; setOnClickListener { action(this) } }
        top.addView(button("Flash: off") { b -> flash = when(flash) { ImageCapture.FLASH_MODE_OFF -> ImageCapture.FLASH_MODE_AUTO; ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON; else -> ImageCapture.FLASH_MODE_OFF }; capture?.flashMode = flash; b.text = when(flash) { ImageCapture.FLASH_MODE_AUTO -> "Flash: auto"; ImageCapture.FLASH_MODE_ON -> "Flash: on"; else -> "Flash: off" } })
        top.addView(button("Diagnostics") { showDiagnostics() })
        controls.addView(top)
        status = TextView(this).apply { setTextColor(Color.WHITE); textSize = 14f; gravity = Gravity.CENTER; text = "Starting camera…" }; controls.addView(status)
        val exposure = SeekBar(this).apply { max = 100; progress = 50; contentDescription = "Exposure compensation" }
        exposure.setOnSeekBarChangeListener(object: SeekBar.OnSeekBarChangeListener { override fun onStartTrackingTouch(s: SeekBar?) {} ; override fun onStopTrackingTouch(s: SeekBar?) {} ; override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { if (user) camera?.let { c -> val range = c.cameraInfo.exposureState.exposureCompensationRange; if(c.cameraInfo.exposureState.isExposureCompensationSupported) c.cameraControl.setExposureCompensationIndex(range.lower + (range.upper-range.lower)*p/100) } } })
        controls.addView(exposure)
        val row = LinearLayout(this).apply { gravity = Gravity.CENTER }
        row.addView(button("Gallery") { try { startActivity(Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)) } catch (e: Exception) { toast("No gallery app available") } })
        row.addView(button("●") { takePhoto() }.apply { textSize = 30f; contentDescription = "Take photo" })
        row.addView(button("Switch") { facing = if(facing == CameraSelector.LENS_FACING_BACK) CameraSelector.LENS_FACING_FRONT else CameraSelector.LENS_FACING_BACK; bindCamera() })
        controls.addView(row); root.addView(controls, FrameLayout.LayoutParams(-1,-2,Gravity.BOTTOM)); setContentView(root)
        val scale = ScaleGestureDetector(this, object: ScaleGestureDetector.SimpleOnScaleGestureListener() { override fun onScale(d: ScaleGestureDetector): Boolean { camera?.let { c -> val z = c.cameraInfo.zoomState.value ?: return true; c.cameraControl.setZoomRatio((z.zoomRatio*d.scaleFactor).coerceIn(z.minZoomRatio,z.maxZoomRatio)) }; return true } })
        preview.setOnTouchListener { _, event -> scale.onTouchEvent(event); if(event.action == MotionEvent.ACTION_UP && !scale.isInProgress) { val point = preview.meteringPointFactory.createPoint(event.x,event.y); camera?.cameraControl?.startFocusAndMetering(FocusMeteringAction.Builder(point).build()) }; true }
        if (ContextCompat.checkSelfPermission(this,Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) startCamera() else permission.launch(Manifest.permission.CAMERA)
    }
    private fun startCamera() { val future = ProcessCameraProvider.getInstance(this); future.addListener({ try { provider = future.get(); bindCamera() } catch(e: Exception) { status.text = "Camera unavailable: ${e.localizedMessage}" } }, ContextCompat.getMainExecutor(this)) }
    private fun bindCamera() { try { val p = provider ?: return; p.unbindAll(); val pv = Preview.Builder().build().also { it.setSurfaceProvider(preview.surfaceProvider) }; val shot = ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY).setFlashMode(flash).build(); camera = p.bindToLifecycle(this,CameraSelector.Builder().requireLensFacing(facing).build(),pv,shot); capture = shot; status.text = "Tap to focus  •  Pinch to zoom  •  Exposure" } catch(e: Exception) { status.text = "Camera unavailable: ${e.localizedMessage}" } }
    private fun takePhoto() { val shot = capture ?: return; val name = "shiao-cam_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(System.currentTimeMillis()); val values = ContentValues().apply { put(MediaStore.Images.Media.DISPLAY_NAME, "$name.jpg"); put(MediaStore.Images.Media.MIME_TYPE,"image/jpeg"); if(Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH,"Pictures/shiao-cam") }; val output = ImageCapture.OutputFileOptions.Builder(contentResolver,MediaStore.Images.Media.EXTERNAL_CONTENT_URI,values).build(); shot.takePicture(output,ContextCompat.getMainExecutor(this),object: ImageCapture.OnImageSavedCallback { override fun onImageSaved(result: ImageCapture.OutputFileResults) { toast("Photo saved") }; override fun onError(e: ImageCaptureException) { toast("Capture failed: ${e.message}") } }) }
    private fun showDiagnostics() { val m = getSystemService(CAMERA_SERVICE) as CameraManager; val report = JSONObject().put("device",Build.MODEL).put("manufacturer",Build.MANUFACTURER).put("android",Build.VERSION.RELEASE); val lenses = JSONArray(); try { for(id in m.cameraIdList) { val c=m.getCameraCharacteristics(id); val map=c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP); val lens=JSONObject().put("id",id).put("facing",c.get(CameraCharacteristics.LENS_FACING)).put("hardwareLevel",c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)).put("focalLengths",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString()).put("apertures",c.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString()).put("sensorSize",c.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.toString()).put("isoRange",c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)?.toString()).put("exposureTimeRangeNs",c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)?.toString()).put("capabilities",c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.joinToString()).put("jpegSizes",map?.getOutputSizes(android.graphics.ImageFormat.JPEG)?.joinToString()); if(Build.VERSION.SDK_INT >= 28) lens.put("physicalCameraIds",c.physicalCameraIds.joinToString()); lenses.put(lens) }; report.put("cameras",lenses); openFileOutput("device-profile.json",MODE_PRIVATE).use { it.write(report.toString(2).toByteArray()) } } catch(e: Exception) { report.put("error",e.toString()) }; android.app.AlertDialog.Builder(this).setTitle("Camera diagnostics").setMessage(report.toString(2)).setPositiveButton("Share") { _,_ -> startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,report.toString(2)),"Share diagnostics")) }.setNegativeButton("Close",null).show() }
    private fun toast(message: String) = Toast.makeText(this,message,Toast.LENGTH_SHORT).show()
    override fun onKeyDown(keyCode: Int, event: android.view.KeyEvent?): Boolean { if(keyCode == android.view.KeyEvent.KEYCODE_VOLUME_UP || keyCode == android.view.KeyEvent.KEYCODE_VOLUME_DOWN) { takePhoto(); return true }; return super.onKeyDown(keyCode,event) }
}
