package com.example.moneybook.domain;
import jakarta.persistence.*;
@Entity @Table(name="categories") public class Category {
 public enum Type { INCOME, EXPENSE }
 @Id @GeneratedValue(strategy=GenerationType.IDENTITY) public Long id;
 @Column(name="ledger_id",nullable=false) public Long ledgerId;
 @Enumerated(EnumType.STRING) @Column(nullable=false) public Type type;
 @Column(nullable=false) public String name;
 public String icon; public String color;
 @Column(name="is_default",nullable=false) public boolean isDefault;
 @Column(nullable=false) public boolean active=true;
 protected Category(){} public Category(Long l,Type t,String n,String i,String c,boolean d){ledgerId=l;type=t;name=n;icon=i;color=c;isDefault=d;}
}
