package com.example.qrapp

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.os.Environment
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.annotation.OptIn
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageProxy
import androidx.camera.core.TorchState
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.camera.core.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.example.qrapp.ui.theme.QrAppTheme
import com.google.mlkit.vision.barcode.BarcodeScanner
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.io.*
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.core.app.NotificationCompat
import androidx.appcompat.app.AlertDialog

class MainActivity : ComponentActivity() {
    private lateinit var cameraExecutor: ExecutorService
    private lateinit var barcodeScanner: BarcodeScanner
    private var previewView: PreviewView?=null
    private val archivoCSV = "QR_DataBase.csv"
    private var camera: Camera? = null



    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        cameraExecutor=Executors.newSingleThreadExecutor()
        barcodeScanner = BarcodeScanning.getClient()
        enableEdgeToEdge()
        setContent {
            QrAppTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    BarcodeScanningScreen(innerPadding)
                }
            }
        }
    }

    @Composable
    fun BarcodeScanningScreen(innerPadding: PaddingValues) {
        var scanResult by remember { mutableStateOf("Escanea el codigo") }
        val context = LocalContext.current

        val requestPermissionLauncher = rememberLauncherForActivityResult(RequestPermission()) { isGranted ->
            if (isGranted) {
                startCamera(context) { result -> scanResult = result }
            } else {
                scanResult = "Permiso denegado"
            }
        }

        LaunchedEffect(true) {
            requestPermissionLauncher.launch(Manifest.permission.CAMERA)
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(innerPadding),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            AndroidView(
                modifier = Modifier.fillMaxSize().weight(1f),
                factory = { context ->
                    PreviewView(context).apply {
                        previewView = this
                    }
                }
            )

            Text(
                text = scanResult,
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyLarge
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    val clip = ClipData.newPlainText("scanResult", scanResult)
                    clipboard.setPrimaryClip(clip)
                    Toast.makeText(context, "copiado al portapapeles", Toast.LENGTH_SHORT).show()
                }) { Text("copiar") }

                Button(onClick = { scanResult = "" }) { Text("limpiar") }

                Button(onClick = {
                    if (scanResult.isNotBlank() && scanResult !in listOf("Escanea el codigo", "Permiso denegado")) {
                        guardarCsv(scanResult)
                        Toast.makeText(context, "Guardado en CSV", Toast.LENGTH_SHORT).show()
                    }
                }) { Text("guardar") }
            }
            Button(onClick = { toggleFlash() }) { Text("linterna") }
            Button(onClick = { }) { Text("ETEK DE PROGRAMACION MOVIL") }
        }
    }

    private fun obtenerArchivo(): File {
        val carpeta = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS)
        if (!carpeta.exists()) carpeta.mkdirs()
        return File(carpeta, archivoCSV)
    }

    private fun guardarCsv(result: String) {
        try {
            val output = obtenerArchivo()
            val writer = BufferedWriter(FileWriter(output, true))
            val datos = parsearQR(result)
            val fecha = SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date())
            val hora = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            writer.write("$fecha,$hora,${datos.nombreCompleto},${datos.ci},${datos.carrera}\n")
            writer.close()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    data class Estudiante(val nombreCompleto: String, val ci: String, val carrera: String)

    private fun parsearQR(qr: String): Estudiante {
        val partes = qr.split(".")
        return try {
            val nombreCompleto = partes.take(partes.size - 3).joinToString(" ")
            val ci = partes[partes.size - 2]
            val carrera = partes.last()
            Estudiante(nombreCompleto, ci, carrera)
        } catch (e: Exception) {
            Estudiante("desconocido", "0000", "sin carrera")
        }
    }

    private fun startCamera(context: Context, onBarcodeDetected: (String) -> Unit) {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(context)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build()
            previewView?.let { preview.setSurfaceProvider(it.surfaceProvider) }

            val imageAnalyzer = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build().also {
                    it.setAnalyzer(cameraExecutor) { imageProxy ->
                        processImageProxy(onBarcodeDetected, imageProxy)
                    }
                }

            val cameraSelector = CameraSelector.DEFAULT_BACK_CAMERA
            cameraProvider.unbindAll()
            camera = cameraProvider.bindToLifecycle(this, cameraSelector, preview, imageAnalyzer)
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(ExperimentalGetImage::class)
    private fun processImageProxy(onBarcodeDetected: (String) -> Unit, imageProxy: ImageProxy) {
        val mediaImage = imageProxy.image
        if (mediaImage != null) {
            val image = InputImage.fromMediaImage(mediaImage, imageProxy.imageInfo.rotationDegrees)
            barcodeScanner.process(image)
                .addOnSuccessListener { barcodes ->
                    for (barcode in barcodes) {
                        val rawValue = barcode.displayValue
                        if (rawValue != null) onBarcodeDetected(rawValue)
                    }
                }
                .addOnFailureListener { e ->
                    onBarcodeDetected("Error: ${e.message}")
                }
                .addOnCompleteListener {
                    imageProxy.close()
                }
        }
    }

    private fun toggleFlash() {
        camera?.cameraControl?.enableTorch(!(camera?.cameraInfo?.torchState?.value == TorchState.ON))
    }

    override fun onDestroy() {
        super.onDestroy()
        cameraExecutor.shutdown()
    }
}



