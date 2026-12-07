package com.example.moneybook.domain;
import jakarta.persistence.*; import java.time.*;
@Entity @Table(name="transactions") public class MoneyTransaction {
 public enum Type { INCOME, EXPENSE, TRANSFER }
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(name="ledger_id",nullable=false) public Long ledgerId;
 @Column(name="client_id") public java.util.UUID clientId;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Type type;
 @Column(nullable=false) public long amount;
 @Column(name="occurred_at",nullable=false) public OffsetDateTime occurredAt;
 @Column(name="category_id") public Long categoryId;
 @Column(name="payment_method_id",nullable=false) public Long paymentMethodId;
 @Column(name="destination_payment_method_id") public Long destinationPaymentMethodId;
 @Column(name="fee_amount", nullable=false) public long feeAmount;
 @Column(name="debit_account_id") public Long debitAccountId;
 public String merchant; public String memo;
 @Column(nullable=false) public String source="MANUAL";
 @Version public long version;
 @Column(name="deleted_at") public OffsetDateTime deletedAt;
 protected MoneyTransaction(){}
 public MoneyTransaction(Long l,Type t,long a,OffsetDateTime o,Long c,Long p,String merchant,String memo){ledgerId=l;type=t;amount=a;occurredAt=o;categoryId=c;paymentMethodId=p;this.merchant=merchant;this.memo=memo;}
}
