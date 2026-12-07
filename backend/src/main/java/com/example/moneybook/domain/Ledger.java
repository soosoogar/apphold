package com.example.moneybook.domain;
import jakarta.persistence.*;
@Entity @Table(name="ledgers") public class Ledger {
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(name="owner_id",nullable=false) public Long ownerId;
 @Column(nullable=false) public String name;
 @Column(nullable=false) public String currency="KRW";
 @Column(nullable=false) public boolean shared;
 protected Ledger(){} public Ledger(Long ownerId,String name){this.ownerId=ownerId;this.name=name;}
}
