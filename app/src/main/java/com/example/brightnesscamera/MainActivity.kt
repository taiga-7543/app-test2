package com.example.brightnesscamera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.brightnesscamera.databinding.ActivityMainBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {
    
    private lateinit var binding: ActivityMainBinding
    private var imageCapture: ImageCapture? = null
    private lateinit var cameraExecutor: ExecutorService
    private var capturedBitmap: Bitmap? = null
    private var originalBitmap: Bitmap? = null
    
    // 権限リクエスト用のランチャー
    private val requestPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grantResults ->
        val allGranted = grantResults.values.all { it }
        if (allGranted) {
            startCamera()
        } else {
            Toast.makeText(this, getString(R.string.permissions_denied), Toast.LENGTH_SHORT).show()
        }
    }
    
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)
        
        // カメラ権限の確認
        if (allPermissionsGranted()) {
            startCamera()
        } else {
            requestPermissionsLauncher.launch(requiredPermissions())
        }
        
        // カメラ実行用のスレッドプール
        cameraExecutor = Executors.newSingleThreadExecutor()
        
        setupUI()
    }
    
    private fun setupUI() {
        // 撮影ボタンのクリックイベント
        binding.captureButton.setOnClickListener {
            capturePhoto()
        }
        
        // 再撮影ボタンのクリックイベント
        binding.retakeButton.setOnClickListener {
            retakePhoto()
        }
        
        // 保存ボタンのクリックイベント
        binding.saveButton.setOnClickListener {
            savePhoto()
        }
        
        // 明るさ調整スライダーのイベント
        binding.brightnessSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && capturedBitmap != null) {
                    binding.brightnessValue.text = "$progress%"
                    adjustBrightness(progress)
                }
            }
            
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })
    }
    
    private fun allPermissionsGranted() = requiredPermissions().all { permission ->
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requiredPermissions(): Array<String> {
        val permissions = mutableListOf(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            permissions.add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
        }
        return permissions.toTypedArray()
    }
    
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        
        cameraProviderFuture.addListener({
            val cameraProvider: ProcessCameraProvider = cameraProviderFuture.get()
            
            val preview = Preview.Builder()
                .build()
                .also {
                    it.setSurfaceProvider(binding.viewFinder.surfaceProvider)
                }
            
            imageCapture = ImageCapture.Builder()
                .build()
            
            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            
            try {
                cameraProvider.unbindAll()
                cameraProvider.bindToLifecycle(
                    this, cameraSelector, preview, imageCapture
                )
            } catch (exc: Exception) {
                Toast.makeText(this, "カメラの起動に失敗しました", Toast.LENGTH_SHORT).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }
    
    private fun capturePhoto() {
        val imageCapture = imageCapture ?: return
        
        val photoFile = File(
            externalCacheDir,
            SimpleDateFormat("yyyy-MM-dd-HH-mm-ss-SSS", Locale.getDefault()).format(System.currentTimeMillis()) + ".jpg"
        )
        
        val outputOptions = ImageCapture.OutputFileOptions.Builder(photoFile).build()
        
        imageCapture.takePicture(
            outputOptions,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onError(exception: ImageCaptureException) {
                    Toast.makeText(this@MainActivity, "撮影に失敗しました", Toast.LENGTH_SHORT).show()
                }
                
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    val savedUri = Uri.fromFile(photoFile)
                    loadCapturedImage(savedUri)
                }
            }
        )
    }
    
    private fun loadCapturedImage(uri: Uri) {
        lifecycleScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    MediaStore.Images.Media.getBitmap(contentResolver, uri)
                }
                
                originalBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                capturedBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                
                // UIを更新
                withContext(Dispatchers.Main) {
                    showCapturedImage()
                    // 自動的に明るさを上げる（デフォルトで70%）
                    binding.brightnessSeekBar.progress = 70
                    adjustBrightness(70)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(this@MainActivity, "画像の読み込みに失敗しました", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    
    private fun showCapturedImage() {
        binding.viewFinder.visibility = android.view.View.GONE
        binding.capturedImageView.visibility = android.view.View.VISIBLE
        binding.capturedImageView.setImageBitmap(capturedBitmap)
        
        // ボタンの表示を切り替え
        binding.captureButton.visibility = android.view.View.GONE
        binding.retakeButton.visibility = android.view.View.VISIBLE
        binding.saveButton.visibility = android.view.View.VISIBLE
        binding.brightnessContainer.visibility = android.view.View.VISIBLE
    }
    
    private fun retakePhoto() {
        binding.viewFinder.visibility = android.view.View.VISIBLE
        binding.capturedImageView.visibility = android.view.View.GONE
        
        // ボタンの表示を切り替え
        binding.captureButton.visibility = android.view.View.VISIBLE
        binding.retakeButton.visibility = android.view.View.GONE
        binding.saveButton.visibility = android.view.View.GONE
        binding.brightnessContainer.visibility = android.view.View.GONE
        
        // 画像をクリア
        capturedBitmap = null
        originalBitmap = null
    }
    
    private fun adjustBrightness(brightness: Int) {
        originalBitmap?.let { original ->
            lifecycleScope.launch {
                val adjustedBitmap = withContext(Dispatchers.Default) {
                    adjustImageBrightness(original, brightness)
                }
                
                withContext(Dispatchers.Main) {
                    capturedBitmap = adjustedBitmap
                    binding.capturedImageView.setImageBitmap(adjustedBitmap)
                }
            }
        }
    }
    
    private fun adjustImageBrightness(bitmap: Bitmap, brightness: Int): Bitmap {
        val adjustedBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
        val canvas = Canvas(adjustedBitmap)
        val paint = Paint()
        
        // 明るさ調整のためのColorMatrixを作成
        val brightnessValue = (brightness - 50) / 50.0f // -1.0 から 1.0 の範囲に変換
        val colorMatrix = ColorMatrix()
        colorMatrix.setSaturation(1.0f) // 彩度を保持
        colorMatrix.setScale(1.0f, 1.0f, 1.0f, 1.0f) // RGBを保持
        colorMatrix.set(floatArrayOf(
            1f, 0f, 0f, 0f, brightnessValue * 255f, // Red
            0f, 1f, 0f, 0f, brightnessValue * 255f, // Green
            0f, 0f, 1f, 0f, brightnessValue * 255f, // Blue
            0f, 0f, 0f, 1f, 0f // Alpha
        ))
        
        paint.colorFilter = ColorMatrixColorFilter(colorMatrix)
        canvas.drawBitmap(bitmap, 0f, 0f, paint)
        
        return adjustedBitmap
    }
    
    private fun savePhoto() {
        capturedBitmap?.let { bitmap ->
            if (!canSaveImage()) {
                Toast.makeText(this, getString(R.string.storage_permission_required), Toast.LENGTH_SHORT).show()
                requestPermissionsLauncher.launch(requiredPermissions())
                return
            }

            lifecycleScope.launch {
                try {
                    val saved = withContext(Dispatchers.IO) {
                        saveImageToGallery(bitmap)
                    }
                    
                    withContext(Dispatchers.Main) {
                        if (saved) {
                            Toast.makeText(this@MainActivity, getString(R.string.image_saved), Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(this@MainActivity, getString(R.string.error_saving_image), Toast.LENGTH_SHORT).show()
                        }
                    }
                } catch (e: Exception) {
                    withContext(Dispatchers.Main) {
                        Toast.makeText(this@MainActivity, getString(R.string.error_saving_image), Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }
    }
    
    private fun canSaveImage(): Boolean {
        return Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q || ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun saveImageToGallery(bitmap: Bitmap): Boolean {
        val filename = "brightness_camera_${System.currentTimeMillis()}.jpg"
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            saveImageForScopedStorage(bitmap, filename)
        } else {
            saveImageForLegacyStorage(bitmap, filename)
        }
    }

    private fun saveImageForScopedStorage(bitmap: Bitmap, filename: String): Boolean {
        return try {
            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/BrightnessCamera")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues)
            uri?.let { insertedUri ->
                contentResolver.openOutputStream(insertedUri)?.use { outputStream ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 90, outputStream)
                } ?: return false

                val updatedValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                contentResolver.update(insertedUri, updatedValues, null, null)
                true
            } ?: false
        } catch (e: Exception) {
            false
        }
    }

    private fun saveImageForLegacyStorage(bitmap: Bitmap, filename: String): Boolean {
        return try {
            val picturesDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
            val appDir = File(picturesDir, "BrightnessCamera")
            if (!appDir.exists() && !appDir.mkdirs()) {
                return false
            }

            val imageFile = File(appDir, filename)
            FileOutputStream(imageFile).use { outputStream ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, outputStream)
            }

            val contentValues = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.DATA, imageFile.absolutePath)
            }

            contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, contentValues) != null
        } catch (e: Exception) {
            false
        }
    }
    
    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}
