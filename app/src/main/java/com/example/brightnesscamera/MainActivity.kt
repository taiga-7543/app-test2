package com.example.brightnesscamera

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import android.widget.SeekBar
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.*
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.brightnesscamera.BuildConfig
import com.example.brightnesscamera.databinding.ActivityMainBinding
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.RequestConfiguration
import androidx.exifinterface.media.ExifInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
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
    private var adjustedBitmap: Bitmap? = null
    private var brightnessJob: Job? = null

    companion object {
        private const val TAG = "MainActivity"
    }
    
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

        setupBannerAd()
        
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
                updateBrightnessLabel(progress)
                if (fromUser && capturedBitmap != null) {
                    adjustBrightness(progress)
                }
            }
            
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        updateBrightnessLabel(binding.brightnessSeekBar.progress)
    }

    private fun setupBannerAd() {
        if (BuildConfig.DEBUG) {
            val requestConfiguration = RequestConfiguration.Builder()
                .setTestDeviceIds(listOf(AdRequest.DEVICE_ID_EMULATOR))
                .build()
            MobileAds.setRequestConfiguration(requestConfiguration)
        }

        binding.adView.adListener = object : AdListener() {
            override fun onAdFailedToLoad(adError: LoadAdError) {
                Log.w(TAG, "Banner failed to load: ${adError.message}")
            }
        }

        binding.adView.post {
            MobileAds.initialize(this@MainActivity) {
                val adRequest = AdRequest.Builder().build()
                binding.adView.loadAd(adRequest)
            }
        }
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
                    decodeAndRotateBitmap(uri)
                } ?: throw IllegalStateException("Bitmap decoding failed")
                
                originalBitmap = bitmap
                capturedBitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true)
                adjustedBitmap = null
                
                // UIを更新
                withContext(Dispatchers.Main) {
                    showCapturedImage()
                    // 自動的に明るさを上げる（デフォルトで55%）
                    binding.brightnessSeekBar.progress = 55
                    adjustBrightness(55)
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
    
    private fun adjustBrightness(progress: Int) {
        originalBitmap?.let { original ->
            brightnessJob?.cancel()
            brightnessJob = lifecycleScope.launch {
                val adjustedBitmap = withContext(Dispatchers.Default) {
                    adjustImageBrightness(original, progress - 50)
                }
                
                withContext(Dispatchers.Main) {
                    capturedBitmap = adjustedBitmap
                    binding.capturedImageView.setImageBitmap(adjustedBitmap)
                }
            }
        }
    }
    
    private fun adjustImageBrightness(bitmap: Bitmap, brightnessAdjustmentPercent: Int): Bitmap {
        val targetBitmap = adjustedBitmap
            ?.takeIf { it.width == bitmap.width && it.height == bitmap.height }
            ?: Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888).also {
                adjustedBitmap = it
            }

        val canvas = Canvas(targetBitmap)
        val paint = Paint()
        
        // 明るさ調整のためのColorMatrixを作成
        val brightnessValue = brightnessAdjustmentPercent / 50.0f // -1.0 から 1.0 の範囲に変換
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
        
        return targetBitmap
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

    private fun decodeAndRotateBitmap(uri: Uri): Bitmap? {
        val displayMetrics = resources.displayMetrics
        val targetWidth = displayMetrics.widthPixels
        val targetHeight = displayMetrics.heightPixels

        val decoded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                decoder.isMutableRequired = true
                val sampleSize = calculateSampleSize(
                    info.size.width,
                    info.size.height,
                    targetWidth,
                    targetHeight
                )
                if (sampleSize > 1) {
                    decoder.setTargetSize(
                        info.size.width / sampleSize,
                        info.size.height / sampleSize
                    )
                }
            }
        } else {
            val boundsOptions = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, boundsOptions)
            }
            val sampleSize = calculateSampleSize(
                boundsOptions.outWidth,
                boundsOptions.outHeight,
                targetWidth,
                targetHeight
            )
            val decodeOptions = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inMutable = true
            }
            contentResolver.openInputStream(uri)?.use { input ->
                BitmapFactory.decodeStream(input, null, decodeOptions)
            }
        } ?: return null

        val orientedBitmap = applyExifOrientation(decoded, uri)
        return if (orientedBitmap.isMutable) orientedBitmap else orientedBitmap.copy(Bitmap.Config.ARGB_8888, true)
    }

    private fun calculateSampleSize(
        srcWidth: Int,
        srcHeight: Int,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        if (srcWidth <= 0 || srcHeight <= 0 || reqWidth <= 0 || reqHeight <= 0) {
            return 1
        }
        var sampleSize = 1
        if (srcHeight > reqHeight || srcWidth > reqWidth) {
            val halfHeight = srcHeight / 2
            val halfWidth = srcWidth / 2
            while ((halfHeight / sampleSize) >= reqHeight && (halfWidth / sampleSize) >= reqWidth) {
                sampleSize *= 2
            }
        }
        return sampleSize.coerceAtLeast(1)
    }

    private fun applyExifOrientation(bitmap: Bitmap, uri: Uri): Bitmap {
        val orientation = runCatching {
            contentResolver.openInputStream(uri)?.use { input ->
                ExifInterface(input).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_UNDEFINED
                )
            } ?: ExifInterface.ORIENTATION_UNDEFINED
        }.getOrDefault(ExifInterface.ORIENTATION_UNDEFINED)

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postScale(-1f, 1f)
                matrix.postRotate(270f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postScale(-1f, 1f)
                matrix.postRotate(90f)
            }
            else -> return bitmap
        }

        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    private fun updateBrightnessLabel(progress: Int) {
        val adjustment = progress - 50
        val formatted = when {
            adjustment > 0 -> "+${adjustment}%"
            else -> "${adjustment}%"
        }
        binding.brightnessValue.text = formatted
    }
    
    override fun onDestroy() {
        brightnessJob?.cancel()
        binding.adView.destroy()
        cameraExecutor.shutdown()
        super.onDestroy()
    }

    override fun onPause() {
        binding.adView.pause()
        super.onPause()
    }

    override fun onResume() {
        super.onResume()
        binding.adView.resume()
    }
}
