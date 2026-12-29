package com.medstock.pro.ui.screens.scanner

import android.Manifest
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.medstock.pro.domain.util.ImageOcrHelper
import com.medstock.pro.ui.theme.MintAccent
import com.medstock.pro.ui.theme.TealPrimary
import kotlinx.coroutines.launch
import java.io.File

/**
 * 100% Free, on-device bill importer & OCR scanner supporting:
 * - Live Camera photo capture (ML Kit OCR)
 * - Upload Bill Image (JPG/PNG/WEBP)
 * - Upload PDF Invoice (PdfRenderer + ML Kit OCR)
 * - Upload CSV / TSV / Excel (.xlsx / HTML-.xls) files
 */
@Composable
fun BillScannerScreen(
    onBack: () -> Unit,
    onOcrTextReady: (String) -> Unit,
    onBillFileSelected: (Uri, onError: (String) -> Unit) -> Unit,
    onManualEntry: () -> Unit,
    onLoadSampleBill: () -> Unit,
    geminiApiKey: String = "",
    onOcrLayoutReady: ((com.medstock.pro.domain.util.OcrLayoutResult) -> Unit)? = null,
    onDraftReady: ((com.medstock.pro.domain.util.ScannedBillDraft) -> Unit)? = null
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var isProcessing by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Reading bill...") }
    var errorMsg by remember { mutableStateOf<String?>(null) }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()
    }

    fun runOcrOnCapturedFile(file: File) {
        isProcessing = true
        statusText = if (geminiApiKey.trim().length >= 15) {
            "Analyzing bill with Free AI + Offline Layout Engine..."
        } else {
            "Auto-rotating & extracting table columns..."
        }
        errorMsg = null
        scope.launch {
            val uri = Uri.fromFile(file)
            val aiDraft = if (geminiApiKey.trim().length >= 15 && onDraftReady != null) {
                com.medstock.pro.domain.util.GeminiBillAiHelper.parseBillImage(context, uri, geminiApiKey)
            } else null
            if (aiDraft != null && aiDraft.items.isNotEmpty() && onDraftReady != null) {
                file.delete()
                onDraftReady(aiDraft)
                isProcessing = false
                return@launch
            }
            val result = ImageOcrHelper.recognizeBillLayoutFromUri(context, uri, file)
            result.onSuccess { layout ->
                if (layout.rowText.isBlank() && layout.tokens.isEmpty()) {
                    errorMsg = "No readable text found. Hold steady in good lighting or upload a file."
                } else if (onOcrLayoutReady != null) {
                    onOcrLayoutReady(layout)
                } else {
                    onOcrTextReady(layout.rowText)
                }
            }.onFailure { e ->
                errorMsg = "OCR failed: ${e.message}"
            }
            isProcessing = false
        }
    }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        hasPermission = it
    }

    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            isProcessing = true
            statusText = "Importing bill (Image / PDF / CSV / Excel)..."
            errorMsg = null
            onBillFileSelected(uri) { err ->
                isProcessing = false
                errorMsg = err
            }
        }
    }

    val supportedMimeTypes = remember {
        arrayOf(
            "image/*",
            "application/pdf",
            "text/csv",
            "text/comma-separated-values",
            "text/tab-separated-values",
            "text/plain",
            "application/vnd.ms-excel",
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet",
            "*/*"
        )
    }

    LaunchedEffect(Unit) {
        if (!hasPermission) permLauncher.launch(Manifest.permission.CAMERA)
    }

    Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    val previewView = PreviewView(ctx)
                    val future = ProcessCameraProvider.getInstance(ctx)
                    future.addListener({
                        val provider = future.get()
                        val preview = Preview.Builder().build().also {
                            it.setSurfaceProvider(previewView.surfaceProvider)
                        }
                        runCatching {
                            provider.unbindAll()
                            provider.bindToLifecycle(
                                lifecycleOwner,
                                CameraSelector.DEFAULT_BACK_CAMERA,
                                preview,
                                imageCapture
                            )
                        }
                    }, ContextCompat.getMainExecutor(ctx))
                    previewView
                }
            )
        } else {
            Column(
                modifier = Modifier.fillMaxSize().padding(28.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Icon(Icons.Default.DocumentScanner, contentDescription = null, tint = Color.White, modifier = Modifier.size(56.dp))
                Spacer(Modifier.height(12.dp))
                Text("Allow camera to scan bills OR upload Image / PDF / CSV / Excel directly.", color = Color.White)
                Spacer(Modifier.height(14.dp))
                Button(onClick = { permLauncher.launch(Manifest.permission.CAMERA) }) { Text("Grant Camera") }
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { fileLauncher.launch(supportedMimeTypes) }) {
                    Text("Upload Bill File (Img/PDF/CSV/XL)", color = Color.White)
                }
            }
        }

        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.6f))
                .statusBarsPadding()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Color.White) }
            Text("Scan / Upload Bill", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 16.sp)
            TextButton(onClick = onLoadSampleBill) {
                Text("Demo Bill", color = MintAccent, fontWeight = FontWeight.SemiBold)
            }
        }

        // Bottom Controls
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .background(Color.Black.copy(alpha = 0.78f))
                .navigationBarsPadding()
                .padding(horizontal = 18.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (errorMsg != null) {
                Text(errorMsg!!, color = Color(0xFFFFB4AB), fontSize = 12.sp)
                Spacer(Modifier.height(8.dp))
            }
            Text(
                "Supports Camera Photo • Image • PDF • CSV • Excel (.xlsx)",
                color = MintAccent,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = { fileLauncher.launch(supportedMimeTypes) },
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = "Upload File", tint = Color.White)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text("Upload File", color = Color.White, fontSize = 10.sp)
                }

                // Shutter Button
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    FilledIconButton(
                        onClick = {
                            if (!hasPermission || isProcessing) return@FilledIconButton
                            isProcessing = true
                            statusText = "Capturing bill photo..."
                            errorMsg = null
                            val outFile = File(context.cacheDir, "bill_scan_${System.currentTimeMillis()}.jpg")
                            val options = ImageCapture.OutputFileOptions.Builder(outFile).build()
                            imageCapture.takePicture(
                                options,
                                ContextCompat.getMainExecutor(context),
                                object : ImageCapture.OnImageSavedCallback {
                                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                                        runOcrOnCapturedFile(outFile)
                                    }

                                    override fun onError(exception: ImageCaptureException) {
                                        outFile.delete()
                                        isProcessing = false
                                        errorMsg = "Capture failed: ${exception.message}"
                                    }
                                }
                            )
                        },
                        modifier = Modifier.size(72.dp),
                        colors = IconButtonDefaults.filledIconButtonColors(containerColor = TealPrimary)
                    ) {
                        Icon(Icons.Default.Camera, contentDescription = "Capture Bill", tint = Color.White, modifier = Modifier.size(34.dp))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text("Scan Photo", color = Color.White, fontSize = 10.sp)
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    IconButton(
                        onClick = onManualEntry,
                        modifier = Modifier.size(52.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.18f))
                    ) {
                        Icon(Icons.Default.EditNote, contentDescription = "Manual Bill", tint = Color.White)
                    }
                    Spacer(Modifier.height(3.dp))
                    Text("Manual", color = Color.White, fontSize = 10.sp)
                }
            }
        }

        if (isProcessing) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.68f)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = MintAccent)
                    Spacer(Modifier.height(12.dp))
                    Text(statusText, color = Color.White, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
