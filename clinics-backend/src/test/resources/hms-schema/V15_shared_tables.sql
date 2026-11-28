-- Test-only: the HMS-owned tables Clinics uses (copied from HMS V15). Real DDL is HMS's Flyway.
create table if not exists document_counters (
    hospital_id uuid         not null,
    doc_type    varchar(32)  not null,
    period      varchar(16)  not null default '-',
    next_value  bigint       not null,
    primary key (hospital_id, doc_type, period)
);
create table if not exists hms_outbox (
    id              uuid         primary key default gen_random_uuid(),
    hospital_id     uuid         not null,
    kind            varchar(40)  not null,
    aggregate_id    uuid         not null,
    idempotency_key varchar(128) not null,
    payload         text         not null,
    status          varchar(10)  not null default 'PENDING',
    attempts        integer      not null default 0,
    next_attempt_at timestamp    not null default now(),
    last_error      text,
    created_at      timestamp    not null default now(),
    sent_at         timestamp,
    constraint ux_hms_outbox_kind_key unique (kind, idempotency_key)
);
