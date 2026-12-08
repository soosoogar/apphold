package com.example.moneybook

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import retrofit2.HttpException
import java.io.IOException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

private const val CARD_SAVE_JOB = 9081
private val cardDate = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
private val cardZone = ZoneId.of("Asia/Seoul")

internal fun scheduleCardAutoSave(context: Context) {
    val rule = CardInbox.autoSaveRule(context) ?: return
    val sessions = (context.applicationContext as MoneybookApplication).sessions
    if (sessions.session?.ledgerId != rule.ledger || CardInbox.eligible(context, rule).isEmpty()) return
    val scheduler = context.getSystemService(JobScheduler::class.java)
    if (scheduler.getPendingJob(CARD_SAVE_JOB) == null) {
        scheduler.schedule(JobInfo.Builder(CARD_SAVE_JOB, ComponentName(context, CardAutoSaveJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setBackoffCriteria(10_000, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
            .build())
    }
}

class CardAutoSaveJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var running: Job? = null
    private enum class Outcome { COMPLETE, RETRY, SIGN_IN }

    override fun onStartJob(params: JobParameters): Boolean {
        running = scope.launch {
            val result = saveApprovals()
            running = null
            jobFinished(params, result == Outcome.RETRY)
            if (result == Outcome.COMPLETE) scheduleCardAutoSave(this@CardAutoSaveJob)
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        running?.cancel()
        running = null
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun saveApprovals(): Outcome {
        val rule = CardInbox.autoSaveRule(this) ?: return Outcome.COMPLETE
        val sessions = (application as MoneybookApplication).sessions
        val session = sessions.session ?: return Outcome.SIGN_IN
        if (session.ledgerId != rule.ledger) return Outcome.COMPLETE
        for (row in CardInbox.eligible(this, rule)) {
            if (CardInbox.autoSaveRule(this) != rule || sessions.session?.memberId != session.memberId) {
                return Outcome.COMPLETE
            }
            val occurredAt = try {
                LocalDateTime.parse(row.date, cardDate).atZone(cardZone).toOffsetDateTime().toString()
            } catch (_: DateTimeParseException) {
                CardInbox.requireReview(this, rule.ledger, row.id)
                continue
            }
            val request = ReceiptConfirm(row.id, ReceiptDetails(row.amount, occurredAt, row.merchant, rule.payment),
                rule.category, null, "CARD_ALERT", checkBeforeCreate = true)
            try {
                sessions.api.confirmReceipt(rule.ledger, request)
                CardInbox.remove(this, rule.ledger, row.id)
                CardInbox.saved.value++
            } catch (_: IOException) {
                return Outcome.RETRY
            } catch (failure: HttpException) {
                when (failure.code()) {
                    401, 403 -> return Outcome.SIGN_IN
                    429, in 500..599 -> return Outcome.RETRY
                    else -> CardInbox.requireReview(this, rule.ledger, row.id)
                }
            }
        }
        return Outcome.COMPLETE
    }
}
