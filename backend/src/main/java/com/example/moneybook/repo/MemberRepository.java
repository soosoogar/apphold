package com.example.moneybook.repo; import com.example.moneybook.domain.Member; import org.springframework.data.jpa.repository.JpaRepository; import java.util.Optional;
public interface MemberRepository extends JpaRepository<Member,Long>{ Optional<Member> findByEmailIgnoreCase(String email); }
