package com.example.moneybook.ledger;

import com.example.moneybook.domain.Ledger;
import com.example.moneybook.repo.LedgerRepository;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/ledgers")
public class LedgerBackupController {
    private static final int VERSION = 1;
    private static final int MAX_BYTES = 8 * 1024 * 1024;
    private static final String DOMAIN = "moneybook-ledger-backup-v1\n";

    private enum Table {
        CATEGORIES("categories", "id,ledger_id,type,name,icon,color,is_default,active", "id"),
        PAYMENTS("payment_methods", "id,ledger_id,type,name,balance,active,linked_account_id", "id"),
        TRANSACTIONS("transactions", "id,ledger_id,type,amount,occurred_at,category_id,payment_method_id,merchant,memo,source,"
            + "version,deleted_at,destination_payment_method_id,fee_amount,debit_account_id,client_id", "id"),
        RECEIPTS("receipt_records", "id,ledger_id,client_id,transaction_id,merchant,amount,occurred_at,source", "id"),
        BUDGETS("monthly_budgets", "ledger_id,budget_month,scope_id,amount,warning_percent", "budget_month,scope_id"),
        RULES("recurring_rules", "id,ledger_id,transaction_type,amount,category_id,payment_id,title,cadence,interval_days,"
            + "anchor_date,next_date,end_date,mode,active,deleted_at", "id"),
        OCCURRENCES("recurring_occurrences", "rule_id,occurrence_date,transaction_id", "rule_id,occurrence_date",
            "rule_id in (select id from recurring_rules where ledger_id=?)"),
        SETTLEMENTS("expense_settlements", "id,ledger_id,transaction_id,payer_id,payer_name,title,amount,mode,created_at", "id"),
        SHARES("expense_shares", "settlement_id,member_id,member_name,amount,sent_at,received_at", "settlement_id,member_id",
            "settlement_id in (select id from expense_settlements where ledger_id=?)"),
        AUDIT("shared_transaction_audit", "id,ledger_id,transaction_id,actor_id,actor_name,operation,recorded_at,"
            + "before_state,after_state,attachment", "id");

        final String name;
        final String columns;
        final String order;
        final String filter;
        Table(String name, String columns, String order) { this(name, columns, order, "ledger_id=?"); }
        Table(String name, String columns, String order, String filter) {
            this.name = name;
            this.columns = columns;
            this.order = order;
            this.filter = filter;
        }
    }

    private final LedgerAccess access;
    private final LedgerRepository ledgers;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final SecretKeySpec signatureKey;

    public LedgerBackupController(LedgerAccess access, LedgerRepository ledgers, JdbcTemplate jdbc, ObjectMapper json,
                                  @Value("${app.backup.secret:${app.jwt-secret}}") String secret) {
        this.access = access;
        this.ledgers = ledgers;
        this.jdbc = jdbc;
        this.json = json;
        this.signatureKey = new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }

    @GetMapping(path = "/{ledger}/backup", produces = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public byte[] export(@PathVariable long ledger, Authentication auth) throws JsonProcessingException {
        var source = access.require(ledger, auth);
        if (!source.ownerId.equals(auth.getPrincipal())) throw ownerOnly();
        var payload = json.createObjectNode().put("sourceLedgerId", ledger).put("ownerId", source.ownerId)
            .put("name", source.name).put("shared", source.shared).put("createdAt", Instant.now().toString());
        var tables = payload.putObject("tables");
        for (var table : Table.values()) {
            var sql = "select coalesce(jsonb_agg(to_jsonb(r) order by " + table.order + "), '[]'::jsonb)::text"
                + " from (select " + table.columns + " from " + table.name + " where " + table.filter + ") r";
            tables.set(table.name, json.readTree(jdbc.queryForObject(sql, String.class, ledger)));
        }
        var envelope = json.createObjectNode().put("version", VERSION);
        envelope.set("data", payload);
        envelope.put("signature", Base64.getUrlEncoder().withoutPadding().encodeToString(sign(payload)));
        var bytes = json.writeValueAsBytes(envelope);
        if (bytes.length > MAX_BYTES) throw tooLarge();
        return bytes;
    }

    @PostMapping(path = "/restore", consumes = MediaType.APPLICATION_JSON_VALUE)
    @Transactional(rollbackFor = IOException.class)
    public SharedLedgerController.Choice restore(@RequestHeader("Idempotency-Key") UUID client,
                                                  HttpServletRequest request, Authentication auth) throws IOException {
        var payload = readVerified(request);
        long member = (Long) auth.getPrincipal();
        if (payload.path("ownerId").asLong() != member) throw ownerOnly();
        var source = access.lockOwner(payload.path("sourceLedgerId").asLong(), auth);
        if (source.shared != payload.path("shared").asBoolean()) throw invalid();
        var previous = jdbc.query("select restored_ledger_id from ledger_restore_requests where source_ledger_id=? and client_id=?",
            (row, i) -> row.getLong(1), source.id, client).stream().findFirst();
        if (previous.isPresent()) return choice(ledgers.findById(previous.get()).orElseThrow());

        var name = payload.path("name").textValue();
        if (name == null || name.isBlank()) throw invalid();
        var restored = new Ledger(member, name.substring(0, Math.min(name.length(), 97)) + " 복원");
        restored.shared = source.shared;
        ledgers.save(restored);
        restoreTables(payload.path("tables"), restored.id);
        if (restored.shared) jdbc.update("""
            insert into ledger_members(ledger_id,member_id,role)
                select ?, member_id, role from ledger_members where ledger_id=?
            """, restored.id, source.id);
        jdbc.update("insert into ledger_restore_requests(source_ledger_id,client_id,restored_ledger_id) values(?,?,?)",
            source.id, client, restored.id);
        return choice(restored);
    }

    private ObjectNode readVerified(HttpServletRequest request) throws IOException {
        var bytes = request.getInputStream().readNBytes(MAX_BYTES + 1);
        if (bytes.length > MAX_BYTES) throw tooLarge();
        try {
            var envelope = json.readTree(bytes);
            if (envelope == null || envelope.path("version").asInt() != VERSION
                    || !(envelope.path("data") instanceof ObjectNode data)) throw invalid();
            var actual = Base64.getUrlDecoder().decode(envelope.path("signature").asText());
            if (!MessageDigest.isEqual(actual, sign(data))) throw invalid();
            return data;
        } catch (IllegalArgumentException | JsonProcessingException failure) {
            throw invalid();
        }
    }

    private byte[] sign(JsonNode payload) throws JsonProcessingException {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(signatureKey);
            mac.update(DOMAIN.getBytes(StandardCharsets.UTF_8));
            return mac.doFinal(json.writeValueAsBytes(payload));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("백업 서명을 처리하지 못했습니다.", failure);
        }
    }

    private void restoreTables(JsonNode tables, long ledger) throws JsonProcessingException {
        var categoryIds = remapIds(rows(tables, Table.CATEGORIES), Table.CATEGORIES);
        var paymentIds = remapIds(rows(tables, Table.PAYMENTS), Table.PAYMENTS);
        var transactionIds = remapIds(rows(tables, Table.TRANSACTIONS), Table.TRANSACTIONS);
        var receiptIds = remapIds(rows(tables, Table.RECEIPTS), Table.RECEIPTS);
        var ruleIds = remapIds(rows(tables, Table.RULES), Table.RULES);
        var settlementIds = remapIds(rows(tables, Table.SETTLEMENTS), Table.SETTLEMENTS);
        remapIds(rows(tables, Table.AUDIT), Table.AUDIT);
        for (var table : Table.values()) {
            var rows = rows(tables, table);
            for (var item : rows) {
                var row = (ObjectNode) item;
                if (row.has("ledger_id")) row.put("ledger_id", ledger);
                switch (table) {
                    case CATEGORIES -> { }
                    case PAYMENTS -> replace(row, "linked_account_id", paymentIds);
                    case TRANSACTIONS -> {
                        replace(row, "category_id", categoryIds);
                        replace(row, "payment_method_id", paymentIds);
                        replace(row, "destination_payment_method_id", paymentIds);
                        replace(row, "debit_account_id", paymentIds);
                    }
                    case RECEIPTS, SETTLEMENTS -> replace(row, "transaction_id", transactionIds);
                    case BUDGETS -> {
                        if (row.path("scope_id").asLong() != 0) replace(row, "scope_id", categoryIds);
                    }
                    case RULES -> {
                        replace(row, "category_id", categoryIds);
                        replace(row, "payment_id", paymentIds);
                        row.put("active", false);
                    }
                    case OCCURRENCES -> {
                        replace(row, "rule_id", ruleIds);
                        replace(row, "transaction_id", transactionIds);
                    }
                    case SHARES -> replace(row, "settlement_id", settlementIds);
                    case AUDIT -> {
                        replace(row, "transaction_id", transactionIds);
                        remapAuditState(row.path("before_state"), categoryIds, paymentIds);
                        remapAuditState(row.path("after_state"), categoryIds, paymentIds);
                        if (row.path("attachment") instanceof ObjectNode attachment) replace(attachment, "id", receiptIds);
                    }
                }
            }
            if (!rows.isEmpty()) jdbc.update("insert into " + table.name + "(" + table.columns + ") select "
                + table.columns + " from jsonb_populate_recordset(null::" + table.name + ",cast(? as jsonb))",
                json.writeValueAsString(rows));
        }
    }

    private Map<Long, Long> remapIds(ArrayNode rows, Table table) {
        var ids = jdbc.queryForList("select nextval(pg_get_serial_sequence(?, 'id')) from generate_series(1,?)",
            Long.class, table.name, rows.size());
        var result = new LinkedHashMap<Long, Long>();
        for (int i = 0; i < rows.size(); i++) {
            var row = (ObjectNode) rows.get(i);
            result.put(row.path("id").longValue(), ids.get(i));
            row.put("id", ids.get(i));
        }
        return result;
    }

    private static ArrayNode rows(JsonNode tables, Table table) {
        if (tables.path(table.name) instanceof ArrayNode array) return array;
        throw invalid();
    }

    private static void replace(ObjectNode row, String field, Map<Long, Long> ids) {
        if (!row.hasNonNull(field)) return;
        var target = ids.get(row.get(field).longValue());
        if (target == null) throw invalid();
        row.put(field, target);
    }

    private static void remapAuditState(JsonNode state, Map<Long, Long> categories, Map<Long, Long> payments) {
        if (state.path("category") instanceof ObjectNode category) replace(category, "id", categories);
        for (var name : new String[]{"payment", "destination", "debitAccount"}) {
            if (state.path(name) instanceof ObjectNode payment) replace(payment, "id", payments);
        }
    }

    private static SharedLedgerController.Choice choice(Ledger ledger) {
        return new SharedLedgerController.Choice(ledger.id, ledger.name, ledger.shared, LedgerAccess.Role.OWNER);
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "유효한 가계부 백업 파일이 아닙니다.");
    }

    private static ResponseStatusException ownerOnly() {
        return new ResponseStatusException(HttpStatus.FORBIDDEN, "원본 가계부 소유자만 백업하거나 복원할 수 있습니다.");
    }

    private static ResponseStatusException tooLarge() {
        return new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "백업 파일은 8MB까지 지원합니다.");
    }
}
