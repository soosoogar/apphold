alter table receipt_records add column source varchar(20) not null default 'RECEIPT';
alter table receipt_records add constraint receipt_record_source_check
    check (source in ('RECEIPT','CARD_ALERT','CSV_IMPORT'));
