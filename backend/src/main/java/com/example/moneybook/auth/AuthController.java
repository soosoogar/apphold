package com.example.moneybook.auth;
import com.example.moneybook.ledger.DefaultCategories;
import com.example.moneybook.domain.*; import com.example.moneybook.repo.*; import jakarta.validation.Valid; import jakarta.validation.constraints.*; import org.springframework.security.crypto.password.PasswordEncoder; import org.springframework.transaction.annotation.Transactional; import org.springframework.web.bind.annotation.*; import java.util.*;
@RestController @RequestMapping("/api/v1/auth") public class AuthController {
 private final MemberRepository members; private final LedgerRepository ledgers; private final DefaultCategories categories; private final PasswordEncoder encoder; private final JwtService jwt;
 private final RefreshSessions sessions;
 public AuthController(MemberRepository m,LedgerRepository l,DefaultCategories c,PasswordEncoder e,JwtService j,RefreshSessions sessions){members=m;ledgers=l;categories=c;encoder=e;jwt=j;this.sessions=sessions;}
 public record Signup(@Email @NotBlank String email,@Size(min=8,max=72) String password,@NotBlank @Size(max=50) String nickname){}
 public record Login(@Email @NotBlank String email,@NotBlank String password){}
 public record AuthResponse(String accessToken,Long memberId,Long ledgerId,String nickname,String refreshToken){}
 public record RefreshRequest(@NotBlank @Pattern(regexp="[A-Za-z0-9_-]{43}") String refreshToken){}
 public record AccessToken(String accessToken){}
 @PostMapping("/signup") @Transactional public AuthResponse signup(@Valid @RequestBody Signup r){if(members.findByEmailIgnoreCase(r.email()).isPresent())throw new IllegalArgumentException("이미 가입된 이메일입니다.");var m=members.save(new Member(r.email().toLowerCase(),encoder.encode(r.password()),r.nickname()));var l=ledgers.save(new Ledger(m.id,m.nickname+"의 가계부"));categories.seed(l.id);return session(m,l);}
 @PostMapping("/login") public AuthResponse login(@Valid @RequestBody Login r){var m=members.findByEmailIgnoreCase(r.email()).orElseThrow(()->new IllegalArgumentException("이메일 또는 비밀번호가 올바르지 않습니다."));if(!encoder.matches(r.password(),m.passwordHash))throw new IllegalArgumentException("이메일 또는 비밀번호가 올바르지 않습니다.");var l=ledgers.findFirstByOwnerIdAndSharedFalseOrderByIdAsc(m.id).orElseThrow();return session(m,l);}
 private AuthResponse session(Member member, Ledger ledger) {
  return new AuthResponse(jwt.issue(member.id), member.id, ledger.id, member.nickname, sessions.create(member.id));
 }
 @PostMapping("/refresh") public AccessToken refresh(@Valid @RequestBody RefreshRequest request) {
  return new AccessToken(jwt.issue(sessions.member(request.refreshToken())));
 }
 @PostMapping("/logout") @ResponseStatus(org.springframework.http.HttpStatus.NO_CONTENT)
 public void logout(@Valid @RequestBody RefreshRequest request) {
  sessions.revoke(request.refreshToken());
 }
}
