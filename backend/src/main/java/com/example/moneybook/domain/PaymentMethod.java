package com.example.moneybook.domain;
import jakarta.persistence.*;
@Entity @Table(name="payment_methods") public class PaymentMethod {
 public enum Type { CASH, ACCOUNT, DEBIT_CARD, CREDIT_CARD }
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(name="ledger_id",nullable=false) public Long ledgerId;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Type type;
 @Column(nullable=false) public String name;
 @Column(nullable=false) public long balance;
 @Column(nullable=false) public boolean active=true;
 @Column(name="linked_account_id") public Long linkedAccountId;
 protected PaymentMethod(){} public PaymentMethod(Long l,Type t,String n,long b){ledgerId=l;type=t;name=n;balance=b;}
}
