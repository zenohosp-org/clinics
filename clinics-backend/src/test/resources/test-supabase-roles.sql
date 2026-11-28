-- Supabase provides these roles; a plain Postgres test container does not. Migrations REVOKE from them.
create role anon nologin;
create role authenticated nologin;
