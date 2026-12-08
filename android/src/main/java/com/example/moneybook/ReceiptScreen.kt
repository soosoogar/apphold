package com.example.moneybook

import android.net.Uri
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.media.ExifInterface
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.Text as RecognizedText
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import kotlinx.coroutines.*
import java.io.File
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.UUID
import java.io.IOException
import kotlinx.coroutines.tasks.await

data class ReceiptDetails(val amount: Long, val occurredAt: String, val merchant: String?, val paymentMethodId: Long?)
data class ReceiptCandidate(val id: Long, val amount: Long, val occurredAt: String, val merchant: String?, val paymentName: String, val score: Int)
data class ReceiptConfirm(val clientId: String, val details: ReceiptDetails, val categoryId: Long?,
                          val existingTransactionId: Long?, val source: String = "RECEIPT",
                          val checkBeforeCreate: Boolean = false)
data class ReceiptResult(val transactionId: Long)

@Composable
internal fun QueuedReceiptReview(entry: PendingTransaction, vm: MoneybookViewModel, close: () -> Unit) {
    val request = checkNotNull(entry.receipt)
    var candidates by remember(entry.id) { mutableStateOf<List<ReceiptCandidate>?>(null) }
    var error by remember(entry.id) { mutableStateOf<String?>(null) }
    var retry by remember(entry.id) { mutableIntStateOf(0) }
    LaunchedEffect(entry.id, retry) {
        error = null
        try {
            candidates = vm.receiptCandidates(request.details)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "중복 후보를 조회하지 못했습니다."
        }
    }
    fun resolve(existing: Long?) {
        try {
            vm.resolveReceipt(entry.id, existing)
            close()
        } catch (_: IOException) {
            error = "선택을 기기에 저장하지 못했습니다."
        }
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text("영수증 중복 확인") },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text("${entry.title} · ${won(entry.amount)}")
                val matches = candidates
                when {
                    error != null -> {
                        Text(checkNotNull(error))
                        TextButton({ retry++ }) { Text("다시 시도") }
                    }
                    matches == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    matches.isEmpty() -> Text("현재 일치하는 카드 거래가 없습니다.")
                    else -> matches.forEach { match ->
                        TextButton({ resolve(match.id) }) {
                            Text("${match.merchant ?: match.paymentName} · ${won(match.amount)}\n" +
                                "${match.paymentName} · ${localTime(match.occurredAt)}")
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button({ resolve(null) }, enabled = candidates != null && error == null) { Text("별도 지출로 저장") }
        },
        dismissButton = { TextButton(close) { Text("닫기") } },
    )
}

internal val paymentTypes = mapOf("ACCOUNT" to "계좌", "CASH" to "현금 지갑", "DEBIT_CARD" to "체크카드", "CREDIT_CARD" to "신용카드")
private val zone = ZoneId.of("Asia/Seoul")
private val dateFormat = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withResolverStyle(ResolverStyle.STRICT)
private val finalTotal = Regex("""(?:최\s*종|[총종])\s*결\s*제\s*금\s*[액역]|[총종]\s*주\s*[문분]\s*금\s*액""")
private val total = Regex("""결\s*제\s*금\s*액|합\s*계|총\s*액|\bTOTAL\b""", RegexOption.IGNORE_CASE)
private val dueTotal = Regex("""[받보반]\s*을\s*금\s*액""")
private val excluded = Regex("""소\s*계|부가세|할인\s*금액|받은|거스름|현금영수증|SUB\s*TOTAL|CHANGE|VAT""", RegexOption.IGNORE_CASE)
private val nonMerchant = Regex(
    """영수증|매출전표|RECEIPT|사업자|전화|주소|영업\s*시간|연중\s*무휴|이용해|감사합니다|주문|출력|발행|인쇄|결제|승인|가맹점|매장\s*명|상호|상품|품\s*명|수량|단가|고객|대표자|카드|배달|부가\s*세|요청|메뉴|번호|법적""",
    RegexOption.IGNORE_CASE,
)
private val merchantLabel = Regex("""^(상\s*호(?:\s*명)?|가맹점\s*명|매장\s*명|점포\s*명)\s*[:：.]?\s*""")
private val brandFooter = Regex("""^([가-힣A-Za-z][가-힣A-Za-z0-9]{1,19})[을를]\s*이용\s*해\s*주셔서""")
private val branchName = Regex("""[가-힣]{2,7}""")
private val branchEnding = Regex("""[가-힣]{2,}점$""")
private val nameWord = Regex("""[가-힣]{2,}|[A-Za-z]{2,}""")
private val receiptHeading = Regex("""\[?\s*(?:영수증|매출전표|RECEIPT)\s*\]?""", RegexOption.IGNORE_CASE)
private val orderHeading = Regex("""[주작추]\s*[문무]\s*서|일\s*[시자]\s*[:：]?$""")
private val datePattern = Regex(
    """(?<![\dA-Z])(\d{4})\s*[-./,]\s*([0-9O]{1,2})\s*[-./,]\s*([0-9O]{1,2})\.?\s*(?:(?:\(\s*([월화수목금급토일])\s*\)?|([월화수목금급토일])\s*\))\s*)?(?:(오전|오후)\s*)?(\d{1,2})\s*:\s*(\d{2})(?!\d)""",
)
private val paymentDateLabel = Regex("""(?:결제|승인|거래)\s*일시""")
private val orderDateLabel = Regex("""[주추]\s*[문무]\s*일\s*시""")
private val printDateLabel = Regex("""(?:출력|발행|인쇄)\s*일시""")
private val detailDateLabel = Regex("""시\s*(?::|：)\s*$""")
private val receiptAmount = Regex("""(?:₩\s*)?(\d{1,3}(?:[,.]\s*\d{3})+|\d+)\s*원?""")
private val misreadWonOnTotal = Regex("""(\d{1,3}(?:[,.]\s*\d{3})+)\h+1""")
internal data class ReceiptFields(val merchant: String, val date: String, val amount: String, val hint: String?)

private data class ReceiptRead(
    val fields: ReceiptFields,
    val dateRank: Int = 0,
    val amountRank: Int = 0,
    val merchantRank: Int = 0,
)

internal fun extractReceipt(text: String): ReceiptFields = parseReceipt(text).fields

private fun parseReceipt(text: String, allowHeaderMerchant: Boolean = true): ReceiptRead {
    val lines = text.lines().map(String::trim).filter(String::isNotEmpty)
    val totals = lines.mapIndexedNotNull { index, line ->
        if (excluded.containsMatchIn(line)) return@mapIndexedNotNull null
        val explicit = finalTotal.find(line)
        val ordinary = total.find(line)
        val label = explicit ?: ordinary ?: dueTotal.find(line) ?: return@mapIndexedNotNull null
        val tail = line.substring(label.range.last + 1).trim().trimStart(':', '：', ' ')
        if (explicit == null && ordinary == null && tail.isBlank()) return@mapIndexedNotNull null
        val printed = tail.ifBlank { lines.getOrNull(index + 1).orEmpty() }
        val digits = receiptAmount.matchEntire(printed)?.groupValues?.get(1)
            ?: explicit?.let { misreadWonOnTotal.matchEntire(printed)?.groupValues?.get(1) }
            ?: return@mapIndexedNotNull null
        val value = digits.filter(Char::isDigit).toLongOrNull()?.takeIf { it > 0 } ?: return@mapIndexedNotNull null
        (if (explicit != null) 3 else if (ordinary != null) 2 else 1) to value
    }
    val strongestTotal = totals.maxOfOrNull { it.first }
    val amount = totals.filter { it.first == strongestTotal }
        .map { it.second }.distinct().singleOrNull()
    val dates = lines.mapIndexedNotNull { index, line ->
        val match = datePattern.find(line) ?: return@mapIndexedNotNull null
        val (year, month, day, weekday, partialWeekday, meridiem, hour, minute) = match.destructured
        val clock = hour.toInt()
        if (meridiem.isNotEmpty() && clock !in 1..12) return@mapIndexedNotNull null
        val hours = when (meridiem) {
            "오전" -> clock % 12
            "오후" -> clock % 12 + 12
            else -> clock
        }
        val date = runCatching {
            LocalDateTime.of(
                year.toInt(), month.replace('O', '0').toInt(), day.replace('O', '0').toInt(), hours, minute.toInt(),
            )
        }.getOrNull() ?: return@mapIndexedNotNull null
        val printedWeekday = weekday.ifEmpty { partialWeekday }.replace('급', '금')
        if (printedWeekday.isNotEmpty() && "월화수목금토일"[date.dayOfWeek.value - 1].toString() != printedWeekday) {
            return@mapIndexedNotNull null
        }
        val prefix = line.substring(0, match.range.first).trimEnd().ifEmpty {
            lines.getOrNull(index - 1).orEmpty().takeIf {
                val label = it.trimEnd(':', '：', ' ')
                paymentDateLabel.matches(label) || orderDateLabel.matches(label) || printDateLabel.matches(label)
            }.orEmpty()
        }
        val priority = when {
            printDateLabel.containsMatchIn(prefix) -> 0
            paymentDateLabel.containsMatchIn(prefix) -> 5
            orderDateLabel.containsMatchIn(prefix) && detailDateLabel.containsMatchIn(prefix) -> 4
            detailDateLabel.containsMatchIn(prefix) -> 3
            orderDateLabel.containsMatchIn(prefix) -> 2
            else -> 1
        }
        priority to date.format(dateFormat)
    }
    val strongestDate = dates.maxOfOrNull { it.first }
    val date = dates.filter { it.first > 0 && it.first == strongestDate }
        .map { it.second }.distinct().singleOrNull()
    val (merchant, merchantRank) = findMerchant(lines, allowHeaderMerchant)
    val paymentText = lines.filterNot { it.contains("현금영수증") }.joinToString("\n")
    val cash = Regex("""현금\s*결제|결제\s*수단\s*[:：]?\s*현금|\bCASH\b""", RegexOption.IGNORE_CASE).containsMatchIn(paymentText)
    val card = Regex("""카드\s*결제|결제\s*수단\s*[:：]?\s*카드|신용카드|체크카드|\bCARD\b""", RegexOption.IGNORE_CASE).containsMatchIn(paymentText)
    val hint = when {
        cash && !card -> "CASH"
        card && !cash -> "CARD"
        else -> null
    }
    return ReceiptRead(ReceiptFields(merchant.take(100), date.orEmpty(), amount?.toString().orEmpty(), hint),
        if (date != null) strongestDate ?: 0 else 0, if (amount != null) strongestTotal ?: 0 else 0, merchantRank)
}

private fun findMerchant(lines: List<String>, allowHeaderMerchant: Boolean): Pair<String, Int> {
    fun isName(value: String) = value.length in 2..45 && value.any(Char::isLetter) &&
        !nonMerchant.containsMatchIn(value) && !excluded.containsMatchIn(value) &&
        !total.containsMatchIn(value) && !datePattern.containsMatchIn(value) &&
        value.count(Char::isDigit) <= 3

    val labels = lines.mapIndexedNotNull { index, line ->
        val label = merchantLabel.find(line) ?: return@mapIndexedNotNull null
        val inline = line.substring(label.range.last + 1).trim()
        val name = inline.ifEmpty { lines.getOrNull(index + 1).orEmpty() }
        name.takeIf(::isName)?.let { label.value to it }
    }
    val names = labels.map { it.second }.distinct()
    if (names.size > 1) return "" to 0
    val named = names.singleOrNull()
    val brand = lines.mapNotNull { brandFooter.find(it)?.groupValues?.get(1) }.distinct().singleOrNull()
    if (named != null) {
        if (brand != null && brand != named && labels.any { it.first.startsWith("매") } && branchName.matches(named)) {
            val branch = if (named.endsWith("점") && named.length > 2) named else "${named}점"
            return "$brand $branch" to 4
        }
        return named to 3
    }
    if (brand != null) return brand to 2
    if (!allowHeaderMerchant) return "" to 0
    fun isHeaderName(value: String) = isName(value) && nameWord.containsMatchIn(value) &&
        value.none { it in "[]:：" } && !value.first().isDigit() && !orderHeading.containsMatchIn(value)
    val headerNames = lines.take(6).filter(::isHeaderName)
    val branchHeader = headerNames.firstOrNull { branchEnding.containsMatchIn(it) }
    if (branchHeader != null) return branchHeader to 2
    if (lines.any { orderDateLabel.containsMatchIn(it) || orderHeading.containsMatchIn(it) }) return "" to 0
    val header = lines.firstOrNull { !receiptHeading.matches(it) }
        ?.takeIf(::isHeaderName).orEmpty()
    return header to if (header.isEmpty()) 0 else 1
}

private suspend fun recognize(context: android.content.Context, uri: Uri): ReceiptFields {
    val image = withContext(Dispatchers.IO) { InputImage.fromFilePath(context, uri) }
    val recognizer = TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
    return try {
        val initial = extractLayout(recognizer.process(image).await())
        if (initial.dateRank > 0 && initial.amountRank == 3) return initial.fields
        val observations = mutableListOf(initial)
        val bitmap = withContext(Dispatchers.IO) {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            var sample = 1
            while (maxOf(bounds.outWidth, bounds.outHeight) / sample > 4096) sample *= 2
            context.contentResolver.openInputStream(uri)?.use {
                BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
            }
        } ?: return initial.fields
        var best = initial
        var bestAngle = 0f
        for (angle in listOf(90f, 270f, 180f)) {
            val rotated = withContext(Dispatchers.Default) { rotateReceipt(bitmap, angle) }
            val task = recognizer.process(InputImage.fromBitmap(rotated, 0))
            task.addOnCompleteListener { rotated.recycle() }
            val fields = extractLayout(task.await())
            observations += fields
            if (receiptScore(fields.fields) > receiptScore(best.fields)) {
                best = fields
                bestAngle = angle
            }
        }
        val enhanced = withContext(Dispatchers.Default) {
            val rotated = if (bestAngle == 0f) bitmap else rotateReceipt(bitmap, bestAngle)
            val result = Bitmap.createBitmap(rotated.width, rotated.height, Bitmap.Config.ARGB_8888)
            val grayscale = ColorMatrix().apply { setSaturation(0f) }
            val contrast = ColorMatrix(floatArrayOf(
                1.5f, 0f, 0f, 0f, -64f,
                0f, 1.5f, 0f, 0f, -64f,
                0f, 0f, 1.5f, 0f, -64f,
                0f, 0f, 0f, 1f, 0f,
            ))
            grayscale.postConcat(contrast)
            Canvas(result).drawBitmap(rotated, 0f, 0f, Paint().apply { colorFilter = ColorMatrixColorFilter(grayscale) })
            if (rotated !== bitmap) rotated.recycle()
            result
        }
        val task = recognizer.process(InputImage.fromBitmap(enhanced, 0))
        task.addOnCompleteListener { enhanced.recycle() }
        observations += extractLayout(task.await())
        if (observations.none { it.amountRank >= 2 }) {
            val crop = withContext(Dispatchers.IO) {
                val orientation = runCatching {
                    context.contentResolver.openInputStream(uri)?.use {
                        ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
                    }
                }.getOrNull()
                val angle = when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> bestAngle
                }
                val upright = if (angle == 0f) bitmap else rotateReceipt(bitmap, angle)
                val top = upright.height / 2
                Bitmap.createBitmap(upright, 0, top, upright.width, upright.height - top).also {
                    if (upright !== bitmap) upright.recycle()
                }
            }
            try {
                val cropped = recognizer.process(InputImage.fromBitmap(crop, 0)).await()
                val reading = extractLayout(cropped, allowHeaderMerchant = false)
                observations += reading
                val skew = Math.toDegrees(kotlin.math.atan(lineSlope(cropped.textBlocks.flatMap { it.lines })))
                if (reading.amountRank < 2 && kotlin.math.abs(skew) in 3.0..28.0) {
                    val flattened = withContext(Dispatchers.Default) {
                        Bitmap.createBitmap(crop, 0, 0, crop.width, crop.height, Matrix().apply {
                            postRotate(-skew.toFloat())
                            postScale(1.35f, 1f)
                        }, true)
                    }
                    val task = recognizer.process(InputImage.fromBitmap(flattened, 0))
                    task.addOnCompleteListener { flattened.recycle() }
                    observations += extractLayout(task.await(), allowHeaderMerchant = false)
                }
            } finally {
                if (crop !== bitmap && currentCoroutineContext().isActive) crop.recycle()
            }
        }
        bitmap.recycle()
        mergeReads(observations).fields
    } finally {
        recognizer.close()
    }
}

private fun rotateReceipt(bitmap: Bitmap, angle: Float) = Bitmap.createBitmap(
    bitmap, 0, 0, bitmap.width, bitmap.height, Matrix().apply { postRotate(angle) }, true,
)

private fun receiptScore(fields: ReceiptFields) =
    listOf(fields.date, fields.amount).count(String::isNotEmpty) * 2 + if (fields.merchant.isEmpty()) 0 else 1

private fun mergeReads(reads: List<ReceiptRead>): ReceiptRead {
    val representative = reads.maxBy { receiptScore(it.fields) }
    fun select(rank: (ReceiptRead) -> Int, value: (ReceiptRead) -> String): Pair<String, Int> {
        val strongest = reads.maxOf(rank)
        if (strongest == 0) return "" to 0
        val counts = reads.filter { rank(it) == strongest }.groupingBy(value).eachCount()
        val most = counts.values.max()
        val chosen = counts.filterValues { it == most }.keys.singleOrNull()
        return (chosen ?: "") to if (chosen == null) 0 else strongest
    }
    val (date, dateRank) = select(ReceiptRead::dateRank) { it.fields.date }
    val (amount, amountRank) = select(ReceiptRead::amountRank) { it.fields.amount }
    val (merchant, merchantRank) = select(ReceiptRead::merchantRank) { it.fields.merchant }
    // Although the date and the header may come from different scans, an order slip still needs a store label or branch.
    val keepMerchant = dateRank !in 2..4 || merchantRank > 1
    return ReceiptRead(
        representative.fields.copy(merchant = if (keepMerchant) merchant else "", date = date, amount = amount),
        dateRank, amountRank, if (keepMerchant) merchantRank else 0,
    )
}

private fun lineSlope(lines: List<RecognizedText.Line>): Double {
    val slopes = lines.mapNotNull { line ->
        val corners = line.cornerPoints?.takeIf { it.size >= 2 } ?: return@mapNotNull null
        val width = corners[1].x - corners[0].x
        if (width < 35) null else ((corners[1].y - corners[0].y).toDouble() / width)
            .takeIf { kotlin.math.abs(it) <= 0.6 }
    }.sorted()
    return slopes.getOrNull(slopes.size / 2) ?: 0.0
}

private fun extractLayout(text: RecognizedText, allowHeaderMerchant: Boolean = true): ReceiptRead {
    val plain = parseReceipt(text.text, allowHeaderMerchant)
    val lines = text.textBlocks.flatMap { it.lines }.filter { it.boundingBox != null }
    val slope = lineSlope(lines)
    fun rowPosition(line: RecognizedText.Line): Double {
        val box = line.boundingBox!!
        return box.centerY() - box.centerX() * slope
    }
    val rows = mutableListOf<MutableList<RecognizedText.Line>>()
    for (line in lines.sortedBy(::rowPosition)) {
        val box = line.boundingBox!!
        val row = rows.lastOrNull()
        if (row != null &&
            kotlin.math.abs(rowPosition(line) - rowPosition(row.first())) <=
            minOf(box.height(), row.first().boundingBox!!.height()) / 2.0
        ) row += line
        else rows += mutableListOf(line)
    }
    val alignedText = rows.joinToString("\n") { row ->
        row.sortedBy { it.boundingBox!!.left }.joinToString(" ") { it.text }
    }
    val aligned = parseReceipt(alignedText, allowHeaderMerchant)
    if (aligned.merchantRank >= 3) return mergeReads(listOf(plain, aligned))

    // On curved paper the label and value can sit on different OCR baselines.
    val merchantRows = lines.mapNotNull labelLine@{ label ->
        if (!merchantLabel.matches(label.text.trim())) return@labelLine null
        val box = label.boundingBox!!
        val corners = label.cornerPoints?.takeIf { it.size >= 2 } ?: return@labelLine null
        if (corners[1].x - corners[0].x <= kotlin.math.abs(corners[1].y - corners[0].y)) return@labelLine null
        val matches = lines.mapNotNull candidateLine@{ candidate ->
            val valueBox = candidate.boundingBox!!
            val value = candidate.text.trim().trimStart(':', '：', ' ')
            if (valueBox.left < box.right || valueBox.left - box.right > box.width() * 5 ||
                !branchName.matches(value) || nonMerchant.containsMatchIn(value)
            ) return@candidateLine null
            val distance = kotlin.math.abs(rowPosition(candidate) - rowPosition(label))
            if (distance > box.height() * 0.8) null else value to distance
        }.sortedBy { it.second }
        val best = matches.firstOrNull() ?: return@labelLine null
        val rival = matches.getOrNull(1)
        if (rival != null && rival.first != best.first && rival.second - best.second < box.height() * 0.25) {
            return@labelLine null
        }
        "${label.text} : ${best.first}"
    }
    if (merchantRows.isEmpty()) return mergeReads(listOf(plain, aligned))
    val linked = parseReceipt((merchantRows + alignedText).joinToString("\n"), allowHeaderMerchant)
    return mergeReads(listOf(plain, aligned, linked))
}

@Composable
internal fun ReceiptChoice(label: String, selected: String?, options: Map<String, String>, select: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = options.isNotEmpty()) {
            Text(selected?.let(options::get) ?: label)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { (key, name) ->
                DropdownMenuItem(text = { Text(name) }, onClick = { open = false; select(key) })
            }
        }
    }
}

@Composable
internal fun ReceiptScreen(state: UiState, vm: MoneybookViewModel, imported: ImportRow? = null,
                           onSaved: () -> Unit = {}, close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var photoPath by rememberSaveable { mutableStateOf<String?>(null) }
    var clientId by rememberSaveable { mutableStateOf(imported?.id ?: UUID.randomUUID().toString()) }
    var merchant by rememberSaveable { mutableStateOf(imported?.merchant.orEmpty()) }
    var date by rememberSaveable { mutableStateOf(imported?.date.orEmpty()) }
    var amount by rememberSaveable { mutableStateOf(imported?.amount?.toString().orEmpty()) }
    var hint by rememberSaveable { mutableStateOf(if (imported == null) null else "CARD") }
    var payment by rememberSaveable { mutableStateOf<String?>(null) }
    var category by rememberSaveable { mutableStateOf<String?>(null) }
    var walletName by rememberSaveable { mutableStateOf("") }
    var stage by rememberSaveable { mutableStateOf(if (imported == null) "image" else "review") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var matches by remember { mutableStateOf<List<ReceiptCandidate>?>(null) }

    fun clearPhoto() {
        photoPath?.let { File(it).delete() }
        photoPath = null
    }
    fun runAction(message: String, work: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { work() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { error = message }
            finally { busy = false }
        }
    }
    fun scan(uri: Uri) {
        stage = "review"
        matches = null
        merchant = ""; date = ""; amount = ""; hint = null; payment = null
        runAction("사진을 읽지 못했습니다. 다시 선택하거나 직접 입력하세요.") {
            try {
                val fields = recognize(context, uri)
                merchant = fields.merchant
                date = fields.date
                amount = fields.amount
                hint = fields.hint
                payment = state.payments.filter {
                    when (fields.hint) {
                        "CASH" -> it.type == "CASH"
                        "CARD" -> it.type == "CREDIT_CARD" || it.type == "DEBIT_CARD"
                        else -> false
                    }
                }.singleOrNull()?.id?.toString()
                if (listOf(merchant, date, amount).all(String::isBlank)) {
                    error = "읽을 수 있는 항목이 없습니다. 다시 촬영하거나 직접 입력하세요."
                }
            } finally { clearPhoto() }
        }
    }
    fun photoUri(file: File) = FileProvider.getUriForFile(context, context.packageName + ".receipts", file)
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri -> uri?.let(::scan) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        if (success) photoPath?.let { scan(photoUri(File(it))) } else clearPhoto()
    }
    fun dismiss() {
        if (!busy) {
            clearPhoto()
            close()
        }
    }
    val timestamp = runCatching { LocalDateTime.parse(date, dateFormat).atZone(zone).toOffsetDateTime() }.getOrNull()
    val value = amount.toLongOrNull()?.takeIf { it > 0 }
    val details = if (timestamp != null && value != null) {
        ReceiptDetails(value, timestamp.toString(), merchant.trim().ifEmpty { null }, payment?.toLongOrNull())
    } else null
    val categories = state.categories.filter { it.type == "EXPENSE" }.associate { it.id.toString() to it.name }
    val payments = state.payments.filter { imported == null || it.type in setOf("CREDIT_CARD", "DEBIT_CARD") }
        .associate { it.id.toString() to (it.name + " · " + paymentTypes[it.type]) }
    val offline = state.offline || state.needsLogin
    val cardPayment = state.payments.any {
        it.id.toString() == payment && it.type in setOf("CREDIT_CARD", "DEBIT_CARD")
    }
    fun confirm(existing: Long?) {
        val confirmed = details ?: return
        runAction("저장에 실패했습니다. 입력값을 확인한 뒤 다시 시도하세요.") {
            val request = ReceiptConfirm(clientId, confirmed, category?.toLongOrNull(), existing,
                imported?.source ?: "RECEIPT",
                checkBeforeCreate = imported == null && existing == null && cardPayment && matches.isNullOrEmpty())
            if (imported == null) {
                vm.queueReceipt(request)
                stage = "queued"
            } else {
                vm.confirmReceipt(request)
                stage = if (existing == null) "saved" else "linked"
            }
        }
    }

    Dialog(onDismissRequest = ::dismiss) {
        Surface(shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.padding(20.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when (imported?.source) {
                    "CSV_IMPORT" -> "CSV 거래 검토"
                    "CARD_ALERT" -> "카드 알림 검토"
                    else -> "영수증 등록"
                }, style = MaterialTheme.typography.headlineSmall)
                if (stage in setOf("saved", "linked", "queued")) {
                    Text(when (stage) {
                        "saved" -> "지출을 저장했습니다."
                        "linked" -> "기존 카드 거래에 자료를 연결했습니다."
                        else -> "영수증을 기기에 저장했습니다. 연결되면 동기화합니다."
                    })
                    Button(onClick = { onSaved(); dismiss() }) { Text("확인") }
                } else {
                    if (imported == null) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(enabled = !busy, onClick = {
                            try {
                                clearPhoto()
                                val folder = File(context.cacheDir, "receipts").apply { mkdirs() }
                                val file = File.createTempFile("receipt-", ".jpg", folder)
                                photoPath = file.path
                                camera.launch(photoUri(file))
                            } catch (_: Exception) {
                                clearPhoto()
                                error = "카메라를 열 수 없습니다. 사진 선택을 사용하세요."
                            }
                        }) { Text("촬영") }
                        OutlinedButton(enabled = !busy, onClick = { picker.launch("image/*") }) { Text("사진 선택") }
                    }
                    if (stage == "image") TextButton(onClick = { stage = "review" }) { Text("직접 입력") }
                    if (stage == "review") {
                        Text("인식된 항목을 확인하고 빈 항목을 채우세요.")
                        OutlinedTextField(merchant, { merchant = it.take(100); matches = null }, enabled = !busy, label = { Text("가맹점") })
                        OutlinedTextField(date, { date = it; matches = null }, enabled = !busy, label = { Text("결제 일시 (YYYY-MM-DD HH:mm)") })
                        OutlinedTextField(amount, { amount = it.filter { ch -> ch in '0'..'9' }; matches = null }, enabled = !busy, label = { Text("최종 결제금액 (원)") })
                        Text(when (hint) {
                            "CASH" -> "현금 결제로 인식했습니다."
                            "CARD" -> "카드 결제로 인식했습니다."
                            else -> "결제수단을 확인하세요."
                        })
                        if (!busy) {
                            ReceiptChoice("결제수단 선택", payment, payments) { payment = it; matches = null }
                            ReceiptChoice("지출 카테고리 선택", category, categories) { category = it }
                            if (imported == null && state.payments.none { it.type == "CASH" }) {
                                OutlinedTextField(walletName, { walletName = it.take(60) }, label = { Text("새 현금 지갑 이름") })
                                TextButton(enabled = walletName.isNotBlank() && !offline, onClick = {
                                    runAction("현금 지갑을 등록하지 못했습니다.") {
                                        payment = vm.addCashWallet(walletName.trim()).id.toString()
                                        matches = null
                                    }
                                }) { Text("현금 지갑 만들기") }
                            }
                        }
                        Button(enabled = !busy && !offline && details != null, onClick = {
                            details?.let { confirmed ->
                                runAction("중복 후보를 조회하지 못했습니다.") { matches = vm.receiptCandidates(confirmed) }
                            }
                        }) { Text("카드 거래 중복 확인") }
                        if (offline && imported == null && matches == null) {
                            if (cardPayment) Text("재연결하면 카드 거래 중복을 먼저 확인합니다.")
                            Button(enabled = !busy && details != null && payment in payments && category in categories,
                                onClick = { confirm(null) }) { Text("기기에 저장") }
                        }
                        matches?.let { candidates ->
                            Text(if (candidates.isEmpty()) "일치하는 카드 거래가 없습니다." else "기존 카드 거래에 연결")
                            candidates.forEach { candidate ->
                                TextButton(enabled = !busy, onClick = { confirm(candidate.id) }) {
                                    val time = OffsetDateTime.parse(candidate.occurredAt).atZoneSameInstant(zone).format(dateFormat)
                                    Text((candidate.merchant ?: candidate.paymentName) + " · " + won(candidate.amount) +
                                        "\n" + candidate.paymentName + " · " + time + " · " + candidate.score + "점")
                                }
                            }
                            Button(enabled = !busy && payment in payments && category in categories, onClick = { confirm(null) }) {
                                Text(if (candidates.isEmpty()) "지출 저장" else "별도 지출로 저장")
                            }
                        }
                    }
                    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    TextButton(enabled = !busy, onClick = ::dismiss) { Text("닫기") }
                }
            }
        }
    }
}
