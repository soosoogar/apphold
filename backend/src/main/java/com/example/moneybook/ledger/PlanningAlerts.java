package com.example.moneybook.ledger;

import com.google.auth.oauth2.GoogleCredentials;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.web.server.ResponseStatusException;

import java.time.*;
import java.util.*;

@RestController
@RequestMapping("/api/v1/ledgers/{ledger}/alerts")
class PlanningAlertController {
    private final LedgerAccess access;
    private final JdbcTemplate jdbc;
    PlanningAlertController(LedgerAccess access, JdbcTemplate jdbc) {
        this.access = access;
        this.jdbc = jdbc;
    }

    record Alert(long id, String kind, String title, String body) {}
    record Device(@NotBlank @Size(max=512) String token) {}

    @GetMapping
    public List<Alert> list(@PathVariable Long ledger, @RequestParam(defaultValue="0") @Min(0) long after, Authentication auth) {
        access.require(ledger, auth);
        return jdbc.query("""
                select id,kind,title,body from planning_alerts
                where ledger_id=? and id>? and created_at>current_timestamp - interval '7 days'
                order by id limit 50
                """, (rs, n) -> new Alert(rs.getLong(1),rs.getString(2),rs.getString(3),rs.getString(4)), ledger, after);
    }

    @PutMapping("/device")
    public void register(@PathVariable Long ledger, @Valid @RequestBody Device device, Authentication auth) {
        if (access.require(ledger, auth).shared) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "개인 가계부의 알림만 등록할 수 있습니다.");
        }
        jdbc.update("""
                insert into push_devices(token,ledger_id,after_id)
                values(?,?,coalesce((select max(id) from planning_alerts),0))
                on conflict(token) do update set ledger_id=excluded.ledger_id,after_id=excluded.after_id
                where push_devices.ledger_id<>excluded.ledger_id
                """, device.token(), ledger);
    }
}

@Component
class PlanningAlerts {
    private final JdbcTemplate jdbc;
    private final String project;
    private final RestClient http = RestClient.create();
    private GoogleCredentials credentials;
    private record Push(String token, long id, String kind, String title, String body) {}

    PlanningAlerts(JdbcTemplate jdbc, @Value("${app.fcm.project-id:}") String project) {
        this.jdbc = jdbc;
        this.project = project;
    }

    @Scheduled(initialDelay = 6000, fixedDelay = 15000)
    void scan() {
        var today = LocalDate.now(PlanningController.ZONE);
        var month = YearMonth.from(today);
        var start = month.atDay(1).atStartOfDay(PlanningController.ZONE).toOffsetDateTime();
        var end = month.plusMonths(1).atDay(1).atStartOfDay(PlanningController.ZONE).toOffsetDateTime();
        jdbc.update("""
                insert into planning_alerts(ledger_id,event_key,kind,title,body)
                select b.ledger_id,
                    concat('budget:', b.budget_month, ':', b.scope_id, ':',
                        case when coalesce(sum(t.amount),0)>=b.amount then 'OVER' else 'WARN' end),
                    'BUDGET',
                    case when coalesce(sum(t.amount),0)>=b.amount then '예산 초과' else '예산 경고' end,
                    '가계부에서 이번 달 예산 사용액을 확인하세요.'
                from monthly_budgets b
                left join transactions t on t.ledger_id=b.ledger_id and t.type='EXPENSE'
                    and t.deleted_at is null and t.occurred_at>=? and t.occurred_at<?
                    and (b.scope_id=0 or b.scope_id=t.category_id)
                where b.budget_month=?
                group by b.ledger_id,b.budget_month,b.scope_id,b.amount,b.warning_percent
                having coalesce(sum(t.amount),0)*100>=cast(b.amount as numeric)*b.warning_percent
                on conflict(ledger_id,event_key) do nothing
                """, start, end, month.toString());
        jdbc.update("""
                insert into planning_alerts(ledger_id,event_key,kind,title,body)
                select ledger_id,concat('recurring:',id,':',next_date),'RECURRING','반복 거래 예정',
                    '내일 실행될 반복 거래가 있습니다. 가계부에서 확인하세요.'
                from recurring_rules where active=true and deleted_at is null and next_date=?
                on conflict(ledger_id,event_key) do nothing
                """, today.plusDays(1));
        if (!project.isBlank()) deliver();
    }

    private void deliver() {
        var pending = jdbc.query("""
                select p.token,a.id,a.kind,a.title,a.body from push_devices p join planning_alerts a
                    on a.ledger_id=p.ledger_id and a.id>p.after_id
                where a.created_at>current_timestamp - interval '1 day'
                    and not exists(select 1 from push_deliveries d where d.token=p.token and d.alert_id=a.id)
                order by a.id limit 100
                """, (rs,n) -> new Push(rs.getString(1),rs.getLong(2),rs.getString(3),rs.getString(4),rs.getString(5)));
        if (pending.isEmpty()) return;
        try {
            if (credentials == null) credentials = GoogleCredentials.getApplicationDefault()
                    .createScoped("https://www.googleapis.com/auth/firebase.messaging");
            credentials.refreshIfExpired();
            for (var item : pending) {
                try {
                    http.post().uri("https://fcm.googleapis.com/v1/projects/{project}/messages:send", project)
                            .headers(h -> h.setBearerAuth(credentials.getAccessToken().getTokenValue()))
                            .contentType(org.springframework.http.MediaType.APPLICATION_JSON)
                            .body(Map.of("message", Map.of("token", item.token(),
                                    "data", Map.of("id", Long.toString(item.id()), "title", item.title(), "body", item.body()),
                                    "android", Map.of("priority", "HIGH", "ttl", "3600s"))))
                            .retrieve().toBodilessEntity();
                    jdbc.update("insert into push_deliveries(token,alert_id) values(?,?) on conflict do nothing", item.token(), item.id());
                } catch (RestClientResponseException e) {
                    if (e.getStatusCode().value() == 404) jdbc.update("delete from push_devices where token=?", item.token());
                    else throw e;
                }
            }
        } catch (Exception failure) {
            LoggerFactory.getLogger(PlanningAlerts.class).warn("FCM 전송 보류: {}", failure.getClass().getSimpleName());
        }
    }
}
