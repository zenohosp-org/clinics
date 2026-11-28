-- ShedLock lock rows: one row per job name, so a @Scheduled job or boot seeder runs on one instance at a time.
-- Shared by every app on this database. Directory creates it first with this exact definition; IF NOT EXISTS
-- makes this a no-op then. Clinics has no Flyway of its own and uses this table, so HMS deploys before Clinics.
-- Columns are timestamp WITHOUT time zone on purpose: ShedLock's usingDbTime() writes
-- timezone('utc', CURRENT_TIMESTAMP), a zone-less UTC value; timestamptz would reinterpret it in the session
-- TimeZone (the JVMs run Asia/Kolkata) and shift every lock by 5h30.
create table if not exists shedlock (
    name       varchar(64)  primary key,
    lock_until timestamp    not null,
    locked_at  timestamp    not null,
    locked_by  varchar(255) not null
);
alter table shedlock enable row level security;
revoke all on shedlock from anon, authenticated;
