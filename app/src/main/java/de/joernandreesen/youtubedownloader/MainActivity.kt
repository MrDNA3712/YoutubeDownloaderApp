package de.joernandreesen.youtubedownloader

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import android.util.Log
import androidx.core.view.WindowCompat
import java.io.EOFException
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.Socket

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, true) // Ensures status bar is handled by the system
        setContent {
            DownloadScreen()
        }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    fun DownloadScreen() {
        var serverHost by remember { mutableStateOf("") }
        var videoUrl by remember { mutableStateOf("") }
        var outputDirUri by remember { mutableStateOf<Uri?>(null) }
        var selectedQuality by remember { mutableStateOf("best") }
        var isQualityDropdownExpanded by remember { mutableStateOf(false) }
        val qualityOptions = listOf("240p", "480p", "720p", "1080p", "1440p", "2160p", "best", "audio_only")

        var downloadProgress by remember { mutableStateOf(0f) }
        var isDownloading by remember { mutableStateOf(false) }
        var userMessage by remember { mutableStateOf("") }

        val selectFolderLauncher = rememberLauncherForActivityResult(
            contract = ActivityResultContracts.OpenDocumentTree(),
            onResult = { uri: Uri? -> // Explicitly type uri
                outputDirUri = uri
                uri?.let {
                    try {
                        val takeFlags: Int = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                             Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        contentResolver.takePersistableUriPermission(it, takeFlags)
                    } catch (e: SecurityException) {
                        e.printStackTrace()
                        userMessage = "Error: Could not get persistent folder permissions."
                    }
                }
            }
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Youtube Downloader", style = androidx.compose.material3.MaterialTheme.typography.headlineSmall)

            OutlinedTextField(
                value = serverHost,
                onValueChange = { serverHost = it },
                label = { Text("Server Host:Port (e.g., 10.0.2.2:1234)") },
                modifier = Modifier.fillMaxWidth(),
                readOnly = isDownloading
            )

            OutlinedTextField(
                value = videoUrl,
                onValueChange = { videoUrl = it },
                label = { Text("Video URL") },
                modifier = Modifier.fillMaxWidth(),
                readOnly = isDownloading
            )

            ExposedDropdownMenuBox(
                expanded = isQualityDropdownExpanded && !isDownloading,
                onExpandedChange = { isQualityDropdownExpanded = !isQualityDropdownExpanded },
                modifier = Modifier.fillMaxWidth()
            ) {
                OutlinedTextField(
                    value = selectedQuality,
                    onValueChange = {},
                    readOnly = true,
                    label = { Text("Quality") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = isQualityDropdownExpanded && !isDownloading) },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(
                    expanded = isQualityDropdownExpanded && !isDownloading,
                    onDismissRequest = { isQualityDropdownExpanded = false }
                ) {
                    qualityOptions.forEach { quality ->
                        DropdownMenuItem(
                            text = { Text(quality) },
                            onClick = {
                                selectedQuality = quality
                                isQualityDropdownExpanded = false
                            }
                        )
                    }
                }
            }

            Button(
                onClick = { selectFolderLauncher.launch(null) },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isDownloading
            ) {
                Text("Select Download Folder")
            }

            Text(text = "Selected Folder: ${outputDirUri?.path ?: "None"}", modifier = Modifier.fillMaxWidth())

            if (isDownloading) {
                LinearProgressIndicator(
                    progress = { downloadProgress }, // Use lambda for progress
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                )
            }

            if (userMessage.isNotBlank()) {
                Text(
                    text = userMessage,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp)
                )
            }

            Spacer(modifier = Modifier.height(8.dp))

            Button(
                onClick = {
                    userMessage = ""
                    downloadProgress = 0f
                    isDownloading = true // Assume valid until a check fails

                    var finalHost = ""
                    var finalPort = 0

                    val hostParts = serverHost.trim().split(':')
                    if (hostParts.size == 2) {
                        finalHost = hostParts[0].trim()
                        val portNum = hostParts[1].trim().toIntOrNull()
                        if (finalHost.isBlank()) {
                            userMessage = "Server host cannot be empty."
                            isDownloading = false
                        } else if (portNum == null || portNum !in 1..65535) {
                            userMessage = "Invalid port number. Must be 1-65535."
                            isDownloading = false
                        } else {
                            finalPort = portNum
                        }
                    } else {
                        userMessage = "Invalid server format. Use Host:Port (e.g., 10.0.2.2:1234)."
                        isDownloading = false
                    }

                    if (!isDownloading) {
                        // A validation above failed, so don't proceed.
                        return@Button
                    }

                    if (videoUrl.isBlank()){
                        userMessage = "Video URL cannot be empty."
                        isDownloading = false
                    } else if (outputDirUri == null) {
                        userMessage = "Please select an output folder."
                        isDownloading = false
                    }

                    if (isDownloading) { // If all checks passed
                        startDownload(
                            finalHost, finalPort, videoUrl, selectedQuality, outputDirUri!!,
                            onProgressUpdate = { progress -> downloadProgress = progress },
                            onMessageUpdate = { message -> userMessage = message },
                            onDownloadFinished = { isDownloading = false }
                        )
                    } else {
                        // Ensure isDownloading is false if any later checks failed before starting download
                        if (videoUrl.isBlank() || outputDirUri == null) {
                           // Message already set and isDownloading is false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                enabled = !isDownloading
            ) {
                Text("Download")
            }
        }
    }
    private fun sanitizeFilename(name: String): String {
        // Replace illegal characters with an underscore
        return name.replace(Regex("[/\\:*?\"<>|]"), "_")
    }
    private fun startDownload(
        host: String, port: Int, url: String, quality: String, dirUri: Uri,
        onProgressUpdate: (Float) -> Unit,
        onMessageUpdate: (String) -> Unit,
        onDownloadFinished: () -> Unit
    ) {
        Thread {
            try {
                Socket(host, port).use { socket ->
                    val outStream = socket.getOutputStream()
                    val inStream = socket.getInputStream()

                    sendString(outStream, url)
                    sendString(outStream, quality)

                    val confirm = readString(inStream)
                    runOnUiThread { onMessageUpdate("Server: $confirm") }

                    val originalFilename = readString(inStream) // Read the original filename
                    val filename = sanitizeFilename(originalFilename) // Sanitize it
                    val filesize = readLong(inStream)

                    // Logging before creating document
                    Log.d("DownloadDebug", "Attempting to create document:")
                    Log.d("DownloadDebug", "Directory URI: ${dirUri.toString()}")
                    Log.d("DownloadDebug", "Original Filename: $originalFilename")
                    Log.d("DownloadDebug", "Sanitized Filename: $filename")
                    Log.d("DownloadDebug", "Filesize: $filesize")

                    if (filesize <= 0) {
                        runOnUiThread { onMessageUpdate("Error: Invalid file size from server ($filesize).") }
                        onDownloadFinished() // Ensure UI state is reset
                        return@Thread
                    }
                    val parentDocumentUri = DocumentsContract.buildDocumentUriUsingTree(
                        dirUri,
                        DocumentsContract.getTreeDocumentId(dirUri)
                    )

                    val documentUri = DocumentsContract.createDocument(contentResolver, parentDocumentUri, "video/mp4", filename) // Use sanitized filename
                    if (documentUri == null) {
                         runOnUiThread {
                            onMessageUpdate("Error creating document. Check folder permissions or URI.")
                        }
                        onDownloadFinished() // Ensure UI state is reset
                        return@Thread
                    }

                    contentResolver.openFileDescriptor(documentUri, "w").use { pfd ->
                        if (pfd == null) {
                            runOnUiThread {
                                onMessageUpdate("Error opening file descriptor.")
                            }
                            onDownloadFinished() // Ensure UI state is reset
                            return@Thread
                        }
                        FileOutputStream(pfd.fileDescriptor).use { fos ->
                            var received: Long = 0
                            val buffer = ByteArray(8192)
                            runOnUiThread { onProgressUpdate(0f) } // Initial progress
                            while (received < filesize) {
                                val read = inStream.read(buffer, 0, buffer.size.coerceAtMost((filesize - received).toInt()))
                                if (read == -1) throw EOFException("Server closed connection prematurely.")
                                fos.write(buffer, 0, read)
                                received += read
                                runOnUiThread { onProgressUpdate(received.toFloat() / filesize.toFloat()) }
                            }
                        }
                    }
                    runOnUiThread {
                        onMessageUpdate("Download complete: $filename")
                    }
                }
            } catch (e: Exception) {
                e.printStackTrace()
                runOnUiThread {
                    onMessageUpdate("Error: ${e.message ?: "Unknown error"}")
                }
            } finally {
                runOnUiThread { onDownloadFinished() }
            }
        }.start()
    }

    private fun sendString(out: OutputStream, text: String) {
        val bytes = text.toByteArray(Charsets.UTF_8)
        out.write(bytes.size.toByteArray(4))
        out.write(bytes)
        out.flush()
    }

    private fun readNBytes(inp: InputStream, n: Int): ByteArray {
        val buffer = ByteArray(n)
        var offset = 0
        while (offset < n) {
            val read = inp.read(buffer, offset, n - offset)
            if (read == -1) throw EOFException("Premature end of stream while reading $n bytes.")
            offset += read
        }
        return buffer
    }

    private fun readString(inp: InputStream): String {
        val lenBytes = readNBytes(inp, 4)
        val len = lenBytes.toInt()
        if (len < 0 || len > 1_000_000) throw IllegalArgumentException("Invalid string length: $len")
        val strBytes = readNBytes(inp, len)
        return String(strBytes, Charsets.UTF_8)
    }

    private fun readLong(inp: InputStream): Long {
        val buf = readNBytes(inp, 8)
        return buf.toLong()
    }

    private fun Int.toByteArray(size: Int): ByteArray =
        ByteArray(size) { i -> (this shr (8 * (size - i - 1)) and 0xFF).toByte() }

    private fun ByteArray.toInt(): Int =
        this.fold(0) { acc, byte -> (acc shl 8) or (byte.toInt() and 0xFF) }

    private fun ByteArray.toLong(): Long =
        this.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xFF) }
}
