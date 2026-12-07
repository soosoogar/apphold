package com.example.moneybook.ledger;

import com.example.moneybook.domain.Ledger;
import com.example.moneybook.repo.LedgerRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.NoSuchElementException;

@RestController
@RequestMapping("/api/v1")
public class SharedLedgerController {
    private final LedgerRepository ledgers;
    private final LedgerAccess access;
    private final DefaultCategories categories;
    private final JdbcTemplate jdbc;
    private final SettlementGuards settlements;
    private final SecureRandom random = new SecureRandom();

    public SharedLedgerController(LedgerRepository ledgers, LedgerAccess access, DefaultCategories categories,
                                  JdbcTemplate jdbc, SettlementGuards settlements) {
        this.ledgers = ledgers;
        this.access = access;
        this.categories = categories;
        this.jdbc = jdbc;
        this.settlements = settlements;
    }

    public enum InviteRole { EDITOR, VIEWER }
    public record Create(@NotBlank @Size(max = 100) String name) {}
    public record Permissions(@NotNull InviteRole role) {}
    public record Join(@NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{24}") String code) {}
    public record Choice(long id, String name, boolean shared, LedgerAccess.Role role) {}
    public record Invitation(String code, OffsetDateTime expiresAt, InviteRole role) {}
    public record Participant(long id, String nickname, LedgerAccess.Role role) {}
    private record StoredInvite(InviteRole role, OffsetDateTime expiresAt, Long usedBy) {}

    @GetMapping("/ledgers")
    public List<Choice> list(Authentication auth) {
        long member = (Long) auth.getPrincipal();
        return jdbc.query("""
            select l.id, l.name, l.shared, case when l.owner_id=? then 'OWNER' else m.role end as role
            from ledgers l left join ledger_members m on m.ledger_id=l.id and m.member_id=?
            where l.owner_id=? or (l.shared and m.member_id is not null)
            order by l.shared, l.id
            """, (row, index) -> new Choice(row.getLong("id"), row.getString("name"), row.getBoolean("shared"),
                LedgerAccess.Role.valueOf(row.getString("role"))), member, member, member);
    }

    @PostMapping("/ledgers/shared")
    @Transactional
    public Choice create(@Valid @RequestBody Create request, Authentication auth) {
        var ledger = new Ledger((Long) auth.getPrincipal(), request.name().trim());
        ledger.shared = true;
        ledgers.save(ledger);
        categories.seed(ledger.id);
        return choice(ledger, LedgerAccess.Role.OWNER);
    }

    @PostMapping("/ledgers/{id}/invitations")
    @Transactional
    public Invitation invite(@PathVariable long id, @Valid @RequestBody Permissions request, Authentication auth) {
        requireShared(access.lockOwner(id, auth));
        var bytes = new byte[18];
        random.nextBytes(bytes);
        var code = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        var expires = OffsetDateTime.now(ZoneOffset.UTC).plusHours(24);
        jdbc.update("insert into ledger_invitations(code_hash,ledger_id,role,expires_at) values(?,?,?,?)",
            hash(code), id, request.role().name(), expires);
        return new Invitation(code, expires, request.role());
    }

    @PostMapping("/ledgers/join")
    @Transactional
    public Choice join(@Valid @RequestBody Join request, Authentication auth) {
        long member = (Long) auth.getPrincipal();
        var key = hash(request.code());
        var id = jdbc.query("select ledger_id from ledger_invitations where code_hash=?",
            (row, index) -> row.getLong(1), key).stream().findFirst().orElseThrow(SharedLedgerController::invalidInvite);
        var ledger = requireShared(ledgers.lock(id).orElseThrow(SharedLedgerController::invalidInvite));
        var invitation = jdbc.query("select role,expires_at,used_by from ledger_invitations where code_hash=?",
            (row, index) -> new StoredInvite(InviteRole.valueOf(row.getString(1)),
                row.getObject(2, OffsetDateTime.class), row.getObject(3, Long.class)),
            key).stream().findFirst().orElseThrow(SharedLedgerController::invalidInvite);
        if (invitation.usedBy() != null && invitation.usedBy() != member) throw invalidInvite();
        if (ledger.ownerId.equals(member)) throw new IllegalArgumentException("이미 소유한 가계부입니다.");
        var existing = jdbc.query("select role from ledger_members where ledger_id=? and member_id=?",
            (row, index) -> LedgerAccess.Role.valueOf(row.getString(1)), id, member).stream().findFirst();
        if (invitation.usedBy() != null) {
            return choice(ledger, existing.orElseThrow(SharedLedgerController::invalidInvite));
        }
        if (!invitation.expiresAt().isAfter(OffsetDateTime.now(ZoneOffset.UTC))) throw invalidInvite();
        if (existing.isPresent()) return choice(ledger, existing.get());
        jdbc.update("insert into ledger_members(ledger_id,member_id,role) values(?,?,?)",
            id, member, invitation.role().name());
        jdbc.update("update ledger_invitations set used_by=? where code_hash=?", member, key);
        return choice(ledger, LedgerAccess.Role.valueOf(invitation.role().name()));
    }

    @GetMapping("/ledgers/{id}/members")
    public List<Participant> members(@PathVariable long id, Authentication auth) {
        var ledger = requireShared(access.require(id, auth));
        return jdbc.query("""
            select m.id, m.nickname, case when m.id=? then 'OWNER' else lm.role end as role
            from members m left join ledger_members lm on lm.member_id=m.id and lm.ledger_id=?
            where m.id=? or lm.member_id is not null
            order by case when m.id=? then 0 else 1 end, m.id
            """, (row, index) -> new Participant(row.getLong(1), row.getString(2),
                LedgerAccess.Role.valueOf(row.getString(3))), ledger.ownerId, id, ledger.ownerId, ledger.ownerId);
    }

    @PutMapping("/ledgers/{id}/members/{member}")
    @Transactional
    public void changeRole(@PathVariable long id, @PathVariable long member,
                           @Valid @RequestBody Permissions request, Authentication auth) {
        requireShared(access.lockOwner(id, auth));
        if (request.role() == InviteRole.VIEWER) settlements.requireNoOutstandingShare(id, member);
        if (jdbc.update("update ledger_members set role=? where ledger_id=? and member_id=?",
                request.role().name(), id, member) == 0) throw new NoSuchElementException("멤버를 찾을 수 없습니다.");
    }

    @DeleteMapping("/ledgers/{id}/members/{member}")
    @Transactional
    public void remove(@PathVariable long id, @PathVariable long member, Authentication auth) {
        requireShared(access.lockOwner(id, auth));
        settlements.requireNoOutstandingShare(id, member);
        jdbc.update("delete from ledger_members where ledger_id=? and member_id=?", id, member);
    }

    private static Ledger requireShared(Ledger ledger) {
        if (!ledger.shared) throw new NoSuchElementException("공유 가계부를 찾을 수 없습니다.");
        return ledger;
    }

    private static Choice choice(Ledger ledger, LedgerAccess.Role role) {
        return new Choice(ledger.id, ledger.name, ledger.shared, role);
    }

    private static IllegalArgumentException invalidInvite() {
        return new IllegalArgumentException("사용할 수 없는 초대 코드입니다.");
    }

    private static String hash(String code) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(code.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
