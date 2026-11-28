package com.sunny.guardian.parent

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.lifecycle.lifecycleScope

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter

import com.sunny.guardian.core.firebase.PairingRepository

import kotlinx.coroutines.launch

class PairingActivity : ComponentActivity() {

    private var qrBitmap by mutableStateOf<Bitmap?>(null)
    private var familyId by mutableStateOf<String?>(null)
    private var loading by mutableStateOf(true)
    private var errorMessage by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContent {
            MaterialTheme {
                PairingScreen(
                    qrBitmap = qrBitmap,
                    familyId = familyId,
                    loading = loading,
                    errorMessage = errorMessage,
                    onDone = { finish() },
                    onRetry = { preparePairing() }
                )
            }
        }

        preparePairing()
    }

    private fun preparePairing() {
        lifecycleScope.launch {

            loading = true
            errorMessage = null

            try {
                val repository = PairingRepository()

                repository.ensureAnonymousSignIn()

                val savedId =
                    FamilyPreferences.getFamilyId(this@PairingActivity)

                val actualId = savedId
                    ?: repository.createFamily().also {
                        FamilyPreferences.saveFamilyId(
                            this@PairingActivity,
                            it
                        )
                    }

                familyId = actualId

                val payload = Uri.Builder()
                    .scheme("guardian")
                    .authority("pair")
                    .appendQueryParameter("version", "1")
                    .appendQueryParameter("familyId", actualId)
                    .build()
                    .toString()

                qrBitmap = generateQrBitmap(payload)

            } catch (exception: Exception) {
                errorMessage =
                    exception.localizedMessage
                        ?: "Unable to create pairing QR code"
            } finally {
                loading = false
            }
        }
    }

    private fun generateQrBitmap(content: String): Bitmap {
        val size = 800

        val matrix = QRCodeWriter().encode(
            content,
            BarcodeFormat.QR_CODE,
            size,
            size
        )

        return Bitmap.createBitmap(
            size,
            size,
            Bitmap.Config.ARGB_8888
        ).apply {
            for (x in 0 until size) {
                for (y in 0 until size) {
                    setPixel(
                        x,
                        y,
                        if (matrix[x, y]) Color.BLACK else Color.WHITE
                    )
                }
            }
        }
    }
}

@Composable
fun PairingScreen(
    qrBitmap: Bitmap?,
    familyId: String?,
    loading: Boolean,
    errorMessage: String?,
    onDone: () -> Unit,
    onRetry: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Guardian Parent",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )

            Spacer(Modifier.height(12.dp))

            Text(
                text = "Family Pairing",
                style = MaterialTheme.typography.titleLarge
            )

            Spacer(Modifier.height(20.dp))

            Card(Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = "Show this QR code to the child phone",
                        style = MaterialTheme.typography.titleMedium
                    )

                    Spacer(Modifier.height(20.dp))

                    when {
                        loading -> CircularProgressIndicator()

                        errorMessage != null -> {
                            Text(
                                text = errorMessage,
                                color = MaterialTheme.colorScheme.error
                            )

                            Button(onClick = onRetry) {
                                Text("Try again")
                            }
                        }

                        qrBitmap != null -> {
                            Image(
                                bitmap = qrBitmap.asImageBitmap(),
                                contentDescription =
                                    "Guardian family pairing QR code",
                                modifier = Modifier.size(280.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    familyId?.let {
                        Text(
                            text = "Family ID",
                            style = MaterialTheme.typography.labelMedium
                        )
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            Spacer(Modifier.height(20.dp))

            Text(
                text = "Open Guardian Child on the other phone and scan this QR code. The child must confirm joining the family.",
                style = MaterialTheme.typography.bodyMedium
            )

            Spacer(Modifier.height(16.dp))

            Button(
                onClick = onDone,
                enabled = !loading
            ) {
                Text("Done")
            }
        }
    }
}
