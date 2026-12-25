package com.example.mymaser.gui.components

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AttachFile
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.mymaser.R
import com.example.mymaser.ai.MIME_PDF
import com.example.mymaser.ai.deleteScans
import com.example.mymaser.awaitOrNull
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val scannerOptions = GmsDocumentScannerOptions.Builder()
    .setGalleryImportAllowed(true)
    .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_PDF)
    .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
    .build()

/** Lets the user scan a paper document or pick a photo or PDF to read with AI. */
@Composable
fun ImportButton(onDocuments: (List<Uri>) -> Unit, modifier: Modifier = Modifier) {
    var menuOpen by remember { mutableStateOf(false) }

    Box(modifier = modifier.fillMaxWidth()) {
        OutlinedButton(
            onClick = { menuOpen = true },
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.small
        ) {
            Icon(
                Icons.Outlined.DocumentScanner,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.import_from_document))
        }
        DocumentMenu(menuOpen, onDismiss = { menuOpen = false }, onDocuments = onDocuments)
    }
}

private val PHOTOS_AND_PDFS = listOf("image/*", MIME_PDF)

/**
 * The ways to choose a document: scanning paper, or picking files of [types]. A scan is a PDF in this
 * app's own cache.
 */
@Composable
fun DocumentMenu(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onDocuments: (List<Uri>) -> Unit,
    onScan: (Uri) -> Unit = { onDocuments(listOf(it)) },
    types: List<String> = PHOTOS_AND_PDFS,
    @StringRes chooseLabel: Int = R.string.import_choose_file
) {
    val activity = LocalActivity.current
    val scope = rememberCoroutineScope()

    val scanner = rememberLauncherForActivityResult(
        ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        if (result.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pdf?.uri
            ?.let(onScan)
    }
    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> onDocuments(uris) }

    DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
        if (activity != null) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.import_scan)) },
                leadingIcon = {
                    Icon(Icons.Outlined.DocumentScanner, contentDescription = null)
                },
                onClick = {
                    onDismiss()
                    scope.launch {
                        // Those of before were read as soon as they came.
                        withContext(Dispatchers.IO) { deleteScans(activity) }
                        val sender = GmsDocumentScanning.getClient(scannerOptions)
                            .getStartScanIntent(activity)
                            .awaitOrNull()
                        if (sender != null) {
                            scanner.launch(IntentSenderRequest.Builder(sender).build())
                        } else {
                            picker.launch(types.toTypedArray())
                        }
                    }
                }
            )
        }
        DropdownMenuItem(
            text = { Text(stringResource(chooseLabel)) },
            leadingIcon = { Icon(Icons.Outlined.AttachFile, contentDescription = null) },
            onClick = {
                onDismiss()
                picker.launch(types.toTypedArray())
            }
        )
    }
}
