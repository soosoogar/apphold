package com.example.moneybook.ledger;

import com.example.moneybook.domain.Ledger;
import com.example.moneybook.repo.LedgerRepository;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;
import java.util.NoSuchElementException;

@Component public class LedgerAccess {
 public enum Role { OWNER, EDITOR, VIEWER }
 private final LedgerRepository repo;
 private final JdbcTemplate jdbc;
 public LedgerAccess(LedgerRepository repo, JdbcTemplate jdbc) { this.repo = repo; this.jdbc = jdbc; }
 public Ledger require(Long id, Authentication auth) {
  var ledger = repo.findById(id).orElseThrow(LedgerAccess::missing);
  role(ledger, (Long) auth.getPrincipal());
  return ledger;
 }
 public void lock(Long id, Authentication auth) {
  var ledger = repo.lock(id).orElseThrow(LedgerAccess::missing);
  if (role(ledger, (Long) auth.getPrincipal()) == Role.VIEWER) {
   throw new ResponseStatusException(HttpStatus.FORBIDDEN, "조회 전용 가계부입니다.");
  }
 }

 Ledger lockOwner(Long id, Authentication auth) {
  var ledger = repo.lock(id).orElseThrow(LedgerAccess::missing);
  if (role(ledger, (Long) auth.getPrincipal()) != Role.OWNER) {
   throw new ResponseStatusException(HttpStatus.FORBIDDEN, "가계부 소유자만 변경할 수 있습니다.");
  }
  return ledger;
 }

 private Role role(Ledger ledger, Long member) {
  if (ledger.ownerId.equals(member)) return Role.OWNER;
  if (!ledger.shared) throw missing();
  return jdbc.query("select role from ledger_members where ledger_id=? and member_id=?",
      (row, index) -> Role.valueOf(row.getString(1)), ledger.id, member).stream()
      .findFirst().orElseThrow(LedgerAccess::missing);
 }

 private static NoSuchElementException missing() { return new NoSuchElementException("가계부를 찾을 수 없습니다."); }
}
