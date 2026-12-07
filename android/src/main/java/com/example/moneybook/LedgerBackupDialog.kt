package com.example.moneybook

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private const val maxBackupBytes = 8 * 1024 * 1024

@Composable
internal fun LedgerBackupDialog(state: UiState, vm: MoneybookViewModel, close: () -> Unit,
                                openRestored: (LedgerChoice) -> Unit) {
    val context = LocalContext.current
    val resolver = context.contentResolver
    val ledger = checkNotNull(state.ledger)
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var file by remember { mutableStateOf<Uri?>(null) }
    var restoreId by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var restored by remember { mutableStateOf<LedgerChoice?>(null) }
    var exportData by remember { mutableStateOf<ByteArray?>(null) }
    val online = !state.offline && !state.needsLogin
    fun action(fallback: String, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        status = null
        error = null
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: HttpException) {
                if (failure.code() == 403) vm.refresh()
                error = when (failure.code()) {
                    400 -> "유효한 가계부 백업 파일이 아닙니다."
                    403, 404 -> "원본 가계부와 소유자 계정을 확인하세요."
                    413 -> "백업 파일은 8MB까지 지원합니다."
                    else -> fallback
                }
            } catch (_: Exception) {
                error = fallback
            } finally {
                busy = false
            }
        }
    }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        val data = exportData
        exportData = null
        if (uri != null) action("백업 파일을 저장하지 못했습니다.") {
            withContext(Dispatchers.IO) {
                resolver.openOutputStream(uri, "wt")?.use { it.write(checkNotNull(data)) }
                    ?: throw IOException("Unable to open backup destination")
            }
            status = "백업 파일을 저장했습니다."
        }
    }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        file = uri
        restoreId = if (uri == null) null else UUID.randomUUID().toString()
        restored = null
        error = null
        status = null
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text("백업·복원") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(ledger.name, style = MaterialTheme.typography.titleMedium)
                Text("서버에 저장된 거래와 잔액, 정산 내역을 JSON 파일로 저장합니다.")
                OutlinedButton({
                    action("서버에서 백업 파일을 받지 못했습니다.") {
                        exportData = vm.ledgerBackup(ledger.id).use { response ->
                            withContext(Dispatchers.IO) { response.byteStream().readBackup() }
                        }
                        val date = LocalDate.now(ZoneId.of("Asia/Seoul"))
                        exporter.launch("moa-${ledger.id}-$date.json")
                    }
                }, enabled = !busy && online && ledger.role == "OWNER") { Text("JSON 백업 저장") }
                HorizontalDivider()
                Text("백업을 새 가계부에 복원합니다.")
                OutlinedButton({ importer.launch(arrayOf("application/json")) }, enabled = !busy && online) {
                    Text("백업 파일 선택")
                }
                if (file != null && restored == null) Text("백업 파일이 선택됐습니다.")
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                status?.let { Text(it) }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            val result = restored
            val selected = file
            when {
                result != null -> Button({ openRestored(result) }) { Text("복원한 가계부 열기") }
                selected != null -> Button({
                    action("복원하지 못했습니다. 백업 파일과 연결을 확인하세요.") {
                        val bytes = withContext(Dispatchers.IO) {
                            resolver.openInputStream(selected)?.use(InputStream::readBackup)
                                ?: throw IOException("Unable to open backup source")
                        }
                        val copied = vm.restoreLedger(checkNotNull(restoreId), bytes)
                        restored = copied
                        status = "복원 완료 · ${copied.name}"
                    }
                }, enabled = online && !busy) { Text("새 가계부로 복원") }
            }
        },
        dismissButton = { TextButton(close, enabled = !busy) { Text("닫기") } },
    )
}

private fun InputStream.readBackup(): ByteArray {
    val buffer = ByteArray(8192)
    val bytes = ByteArrayOutputStream()
    while (true) {
        val count = read(buffer)
        if (count < 0) return bytes.toByteArray()
        if (bytes.size() + count > maxBackupBytes) throw IOException("Backup exceeds size limit")
        bytes.write(buffer, 0, count)
    }
}
