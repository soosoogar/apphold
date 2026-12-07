package com.example.moneybook

import android.content.ClipData
import android.content.ClipboardManager
import android.os.PersistableBundle
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException

internal fun ledgerRole(role: String) = when (role) {
    "OWNER" -> "소유자"
    "EDITOR" -> "편집자"
    else -> "조회자"
}

private val inviteRoles = mapOf("EDITOR" to "편집자", "VIEWER" to "조회자")

@Composable
internal fun SharedLedgerPicker(state: UiState, vm: MoneybookViewModel, close: () -> Unit, openBackup: () -> Unit) {
    val scope = rememberCoroutineScope()
    val selected = checkNotNull(state.ledger)
    val context = LocalContext.current
    val online = !state.offline && !state.needsLogin
    var ledgers by remember { mutableStateOf(listOf(vm.personalLedger())) }
    var members by remember { mutableStateOf(emptyList<LedgerParticipant>()) }
    var panel by remember { mutableStateOf("list") }
    var input by remember { mutableStateOf("") }
    var role by remember { mutableStateOf("EDITOR") }
    var invite by remember { mutableStateOf<LedgerInvite?>(null) }
    var removing by remember { mutableStateOf<LedgerParticipant?>(null) }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var copied by remember { mutableStateOf(false) }

    fun action(message: String, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: HttpException) {
                error = if (failure.code() == 403 || failure.code() == 404) "가계부 접근 권한을 확인하세요." else message
            } catch (_: Exception) {
                error = message
            } finally {
                busy = false
            }
        }
    }
    fun open(ledger: LedgerChoice) {
        vm.selectLedger(ledger)
        close()
    }
    fun changePanel(next: String) {
        panel = next
        input = ""
        error = null
        invite = null
        copied = false
    }
    LaunchedEffect(online) {
        if (online) action("가계부 목록을 불러오지 못했습니다.") { ledgers = vm.availableLedgers() }
    }
    AlertDialog(
        onDismissRequest = { if (!busy) close() },
        title = { Text(when (panel) {
            "create" -> "공유 가계부 만들기"
            "join" -> "초대 코드로 참여"
            "members" -> "멤버·초대"
            else -> "가계부 전환"
        }) },
        text = {
            Column(Modifier.heightIn(max = 500.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (panel) {
                    "create", "join" -> OutlinedTextField(
                        input, { input = it.take(if (panel == "create") 100 else 30) },
                        label = { Text(if (panel == "create") "가계부 이름" else "초대 코드") },
                        singleLine = true, enabled = !busy, modifier = Modifier.fillMaxWidth(),
                    )
                    "members" -> {
                        Text(selected.name, style = MaterialTheme.typography.titleMedium)
                        members.forEach { member ->
                            Text("${member.nickname} · ${ledgerRole(member.role)}")
                            if (selected.role == "OWNER" && member.role != "OWNER") {
                                Row {
                                    val next = if (member.role == "EDITOR") "VIEWER" else "EDITOR"
                                    TextButton({ action("멤버 권한을 변경하지 못했습니다.") {
                                        vm.changeRole(selected.id, member.id, next)
                                        members = vm.participants(selected.id)
                                    } }, enabled = online && !busy) { Text("${ledgerRole(next)}로 변경") }
                                    TextButton({ removing = member }, enabled = online && !busy) { Text("제거") }
                                }
                            }
                        }
                        if (selected.role == "OWNER") {
                            HorizontalDivider()
                            ReceiptChoice("초대 권한", role, inviteRoles) { role = it; invite = null; copied = false }
                            Button({
                                action("초대 코드를 만들지 못했습니다.") {
                                    invite = vm.createInvite(selected.id, role)
                                    copied = false
                                }
                            }, enabled = online && !busy) { Text("초대 코드 만들기") }
                            invite?.let { result ->
                                SelectionContainer { Text(result.code, style = MaterialTheme.typography.titleMedium) }
                                Text("${ledgerRole(result.role)} · ${localTime(result.expiresAt)}까지 · 한 계정만 사용")
                                TextButton({
                                    val clip = ClipData.newPlainText("가계부 초대 코드", result.code)
                                    clip.description.extras = PersistableBundle().apply {
                                        putBoolean("android.content.extra.IS_SENSITIVE", true)
                                    }
                                    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                                    copied = true
                                }) { Text(if (copied) "복사됨" else "코드 복사") }
                            }
                        }
                    }
                    else -> {
                        ledgers.forEach { ledger ->
                            TextButton({ open(ledger) }, enabled = !busy && (!ledger.shared || online)) {
                                Text(if (ledger.id == vm.personalLedger().id) "개인 가계부" else ledger.name)
                                if (ledger.id == selected.id) Text(" · 사용 중")
                                else if (ledger.shared) Text(" · ${ledgerRole(ledger.role)}")
                            }
                        }
                        if (selected.shared) TextButton({
                            changePanel("members")
                            action("멤버를 불러오지 못했습니다.") { members = vm.participants(selected.id) }
                        }, enabled = online && !busy) { Text("멤버·초대") }
                        if (selected.role == "OWNER") {
                            TextButton(openBackup, enabled = online && !busy) { Text("백업·복원") }
                        }
                        HorizontalDivider()
                        TextButton({ changePanel("create") }, enabled = online && !busy) { Text("공유 가계부 만들기") }
                        TextButton({ changePanel("join") }, enabled = online && !busy) { Text("초대 코드로 참여") }
                        if (!online) Text("공유 가계부를 새로 열려면 연결이 필요합니다.")
                    }
                }
                if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            when (panel) {
                "create" -> Button({ action("공유 가계부를 만들지 못했습니다.") {
                    open(vm.createShared(input.trim()))
                } }, enabled = online && !busy && input.isNotBlank()) { Text("만들기") }
                "join" -> Button({ action("사용할 수 없는 초대 코드이거나 연결이 끊겼습니다.") {
                    open(vm.joinShared(input.trim()))
                } }, enabled = online && !busy && input.trim().length == 24) { Text("참여") }
                else -> TextButton(close, enabled = !busy) { Text("닫기") }
            }
        },
        dismissButton = {
            if (panel != "list") TextButton({ changePanel("list") }, enabled = !busy) { Text("뒤로") }
        },
    )
    removing?.let { member ->
        AlertDialog(
            onDismissRequest = { removing = null },
            title = { Text("멤버 제거") },
            text = { Text("${member.nickname}님의 공유 가계부 접근을 해제할까요?") },
            confirmButton = { Button({
                removing = null
                action("멤버를 제거하지 못했습니다.") {
                    vm.removeParticipant(selected.id, member.id)
                    members = vm.participants(selected.id)
                }
            }) { Text("제거") } },
            dismissButton = { TextButton({ removing = null }) { Text("취소") } },
        )
    }
}
