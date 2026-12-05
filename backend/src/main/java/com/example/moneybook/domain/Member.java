package com.example.moneybook.domain;
import jakarta.persistence.*;
@Entity @Table(name="members") public class Member {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(nullable=false,unique=true) public String email;
 @Column(name="password_hash",nullable=false) public String passwordHash;
 @Column(nullable=false) public String nickname;
 @Column(nullable=false) public String timezone="Asia/Seoul";
 @Column(nullable=false) public String currency="KRW";
 @Column(nullable=false) public String status="ACTIVE";
 protected Member() {} public Member(String e,String p,String n){email=e;passwordHash=p;nickname=n;}
}
